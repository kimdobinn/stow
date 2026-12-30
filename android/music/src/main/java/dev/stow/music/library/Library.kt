package dev.stow.music.library

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** The songs, playlists, likes, history and downloads on this phone: one file, written shortly after a change. */
@OptIn(FlowPreview::class)
class Library(private val file: File, scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryState> = _state.asStateFlow()
    val now: LibraryState get() = _state.value

    init {
        scope.launch(Dispatchers.IO) { _state.drop(1).debounce(400).collect { save() } }
    }

    fun edit(change: (LibraryState) -> LibraryState) = _state.update(change)

    /** Written now, for what mustn't wait (the app leaving the screen). */
    @Synchronized
    fun save() {
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(LibraryJson.encode(LibraryEdits.forget(now)))
            if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        }.onFailure { Log.e("StowMusic", "Couldn't save the library", it) }
    }

    private fun load(): LibraryState {
        if (!file.exists()) return LibraryState()
        return runCatching { LibraryJson.decode(file.readText()) }.getOrElse {
            // Kept, not overwritten: it holds someone's playlists.
            Log.e("StowMusic", "The library can't be read", it)
            file.copyTo(File(file.parentFile, "${file.name}.unreadable"), overwrite = true)
            LibraryState()
        }
    }

    fun toggleLike(song: Song) = edit { LibraryEdits.like(it, song, song.id !in it.liked) }

    fun addArtist(artist: FavoriteArtist) = edit { s -> s.copy(artists = listOf(artist) + s.artists.filterNot(artist::same)) }
    fun removeArtist(artist: FavoriteArtist) = edit { s -> s.copy(artists = s.artists.filterNot(artist::same)) }

    fun newList(name: String, songs: List<Song> = emptyList(), sourceId: String? = null): SongList {
        val list = SongList(UUID.randomUUID().toString(), name.trim(), songs.map { it.id }.distinct(), clock(), sourceId)
        edit { LibraryEdits.know(it, songs).copy(lists = listOf(list) + it.lists) }
        return list
    }

    fun rename(id: String, name: String) = editList(id) { it.copy(name = name.trim()) }
    fun deleteList(id: String) = edit { s -> s.copy(lists = s.lists.filterNot { it.id == id }) }
    /** At the end; songs already in it stay where they are. Returns how many were new. */
    fun addTo(id: String, songs: List<Song>): Int {
        val had = now.lists.firstOrNull { it.id == id }?.songIds?.toSet() ?: return 0
        val new = songs.filter { it.id !in had }.distinctBy { it.id }
        edit { LibraryEdits.know(it, new) }
        editList(id) { it.copy(songIds = it.songIds + new.map(Song::id)) }
        return new.size
    }
    fun removeFrom(id: String, songId: String) = editList(id) { it.copy(songIds = it.songIds - songId) }

    private fun editList(id: String, change: (SongList) -> SongList) =
        edit { s -> s.copy(lists = s.lists.map { if (it.id == id) change(it) else it }) }

    /** A playlist read from YouTube: the one imported from it before is brought up to date, or a new one is made. */
    fun import(title: String, sourceId: String, songs: List<Song>) = edit { LibraryEdits.import(it, title, sourceId, songs, clock()) { UUID.randomUUID().toString() } }

    fun likeAll(songs: List<Song>) = edit { s -> LibraryEdits.know(s, songs).let { it.copy(liked = (it.liked + songs.map(Song::id)).distinct()) } }

    /** Brings a backup's library into this one. */
    fun restore(saved: LibraryState) = edit { Backup.merge(it, saved) }

    fun played(song: Song) = edit { LibraryEdits.played(it, song, clock()) }
    fun skipped(id: String) = edit { s -> s.copy(stats = s.stats + (id to (s.stats[id] ?: PlayStat()).let { it.copy(skips = it.skips + 1) })) }

    fun setDownload(id: String, download: Download?) = edit { s -> s.copy(downloads = if (download == null) s.downloads - id else s.downloads + (id to download)) }

    /** Asks for downloads; ones already here or waiting are left alone. */
    fun queueDownloads(songs: List<Song>) = edit { s ->
        val at = clock()
        val new = songs.distinctBy { it.id }.filter { s.downloads[it.id]?.state.let { state -> state == null || state == DownloadState.FAILED } }
        LibraryEdits.know(s, new).let { known ->
            known.copy(downloads = known.downloads + new.mapIndexed { i, song -> song.id to Download(DownloadState.QUEUED, at = at + i) })
        }
    }
}

/** What each change does to the library, apart from the file so it's tested. */
object LibraryEdits {
    const val RECENT = 300

    fun know(state: LibraryState, songs: List<Song>): LibraryState {
        // A mix doesn't say whether a song is official; what a search said of it stays.
        val new = songs.map { song -> if (song.official == null) song.copy(official = state.songs[song.id]?.official) else song }.filter { state.songs[it.id] != it }
        return if (new.isEmpty()) state else state.copy(songs = state.songs + new.associateBy { it.id })
    }

    fun like(state: LibraryState, song: Song, on: Boolean): LibraryState =
        know(state, listOf(song)).let { it.copy(liked = if (on) listOf(song.id) + (it.liked - song.id) else it.liked - song.id) }

    fun played(state: LibraryState, song: Song, now: Long): LibraryState {
        val known = know(state, listOf(song))
        val stat = known.stats[song.id] ?: PlayStat()
        return known.copy(recent = (listOf(song.id) + (known.recent - song.id)).take(RECENT),
                          stats = known.stats + (song.id to stat.copy(plays = stat.plays + 1, lastPlayed = now)))
    }

    /** Songs added here to an imported playlist stay when it's imported again; ones gone from YouTube do too. */
    fun import(state: LibraryState, title: String, sourceId: String, songs: List<Song>, now: Long, newId: () -> String): LibraryState {
        val known = know(state, songs)
        val ids = songs.map(Song::id).distinct()
        val old = known.lists.firstOrNull { it.sourceId == sourceId }
            ?: return known.copy(lists = listOf(SongList(newId(), title, ids, now, sourceId)) + known.lists)
        return known.copy(lists = known.lists.map { if (it.id == old.id) it.copy(songIds = ids + (old.songIds - ids.toSet())) else it })
    }

    /** Without the songs nothing mentions any more (seen once in a queue, say). */
    fun forget(state: LibraryState): LibraryState {
        val used = HashSet<String>(state.liked)
        state.lists.forEach { used += it.songIds }
        used += state.recent
        used += state.downloads.keys
        state.queue?.let { used += it.ids; used += it.original }
        val stats = state.stats.filterKeys { it in used }
        return state.copy(songs = state.songs.filterKeys { it in used }, stats = stats)
    }
}
