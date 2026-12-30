package dev.stow.music.library

import org.json.JSONObject

/**
 * The library as a file to keep: songs, playlists, likes and history, and which songs were
 * downloaded (not the sound itself; it's downloaded again). Bringing one back adds what's missing and
 * takes nothing away.
 */
object Backup {
    private const val APP = "Stow Music"

    fun encode(state: LibraryState): String = JSONObject(LibraryJson.encode(LibraryEdits.forget(state.copy(queue = null)))).put("app", APP).toString()

    /** Null when the file is something else. */
    fun decode(text: String): LibraryState? = runCatching {
        val o = JSONObject(text)
        if (o.optString("app") == APP) LibraryJson.decode(text) else null
    }.getOrNull()

    fun merge(now: LibraryState, saved: LibraryState): LibraryState {
        val lists = now.lists.map { list ->
            val old = saved.lists.filter { it.id == list.id || (it.sourceId != null && it.sourceId == list.sourceId) }
            list.copy(songIds = (list.songIds + old.flatMap { it.songIds }).distinct())
        }
        val new = saved.lists.filter { old -> now.lists.none { it.id == old.id || (it.sourceId != null && it.sourceId == old.sourceId) } }
        val stats = (now.stats.keys + saved.stats.keys).associateWith { id ->
            val (a, b) = (now.stats[id] ?: PlayStat()) to (saved.stats[id] ?: PlayStat())
            PlayStat(maxOf(a.plays, b.plays), maxOf(a.skips, b.skips), maxOf(a.lastPlayed, b.lastPlayed))
        }
        return now.copy(
            songs = saved.songs + now.songs,
            liked = (now.liked + saved.liked).distinct(),
            lists = lists + new,
            recent = (now.recent + saved.recent).distinct().sortedByDescending { stats[it]?.lastPlayed ?: 0 }.take(LibraryEdits.RECENT),
            stats = stats,
            artists = now.artists + saved.artists.filter { old -> now.artists.none(old::same) },
            downloads = saved.downloads.filterValues { it.state != DownloadState.FAILED }.mapValues { Download(DownloadState.QUEUED, at = it.value.at) } + now.downloads,
        )
    }
}
