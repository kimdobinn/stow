package dev.stow.music.library

/** A song: a YouTube video, with its title and artist worked out from the video's (see SongTitle). */
data class Song(
    /** The video's id. */
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0,
    /** As its artist put it out (true) or someone's version of it (false); null when that can't be told. See [dev.stow.music.youtube.Official]. */
    val official: Boolean? = null,
) {
    val shareUrl: String get() = "https://music.youtube.com/watch?v=$id"
    /** 16:9; shown cropped to a square. */
    val art: String get() = "https://i.ytimg.com/vi/$id/mqdefault.jpg"
    val largeArt: String get() = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
    /** The largest that every video has a 16:9 picture in. */
    val fallbackArt: String get() = "https://i.ytimg.com/vi/$id/hq720.jpg"
}

/** A playlist on this phone. `sourceId`: the YouTube playlist it was imported from. */
data class SongList(
    val id: String,
    val name: String,
    val songIds: List<String>,
    val createdAt: Long,
    val sourceId: String? = null,
)

/** An artist you picked, to hear more of. */
data class FavoriteArtist(
    val name: String,
    /** Their channel on YouTube; null when they have none of their own. */
    val channel: String?,
    val artUrl: String?,
    /** A song of theirs, which leads to them when there's no channel. */
    val songId: String,
) {
    /** One artist, under this channel or this name. */
    fun same(other: FavoriteArtist) = same(other.channel, other.name)
    fun same(channel: String?, name: String) = (channel != null && channel == this.channel) || key(name).let { it.isNotEmpty() && it == key(this.name) }
    private fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}

/** A playlist on YouTube, as search and the account list it. */
data class RemoteList(val id: String, val title: String, val byline: String, val countText: String, val artUrl: String?)

/** How often a song was played here. */
data class PlayStat(val plays: Int = 0, val skips: Int = 0, val lastPlayed: Long = 0)

enum class DownloadState { QUEUED, DONE, FAILED }

data class Download(val state: DownloadState, val bytes: Long = 0, val at: Long = 0, val error: String? = null)

/** The queue as it was left, to go on with after the app was closed. */
data class SavedQueue(val ids: List<String>, val original: List<String>, val index: Int, val positionMs: Long, val shuffled: Boolean, val source: String,
                      /** The screen it was started from, to go back to. */ val from: String? = null)

/** Everything kept on this phone. */
data class LibraryState(
    /** Every song anything below mentions. */
    val songs: Map<String, Song> = emptyMap(),
    /** Newest first. */
    val liked: List<String> = emptyList(),
    /** Newest first. */
    val lists: List<SongList> = emptyList(),
    /** Played songs, latest first, each once. */
    val recent: List<String> = emptyList(),
    val stats: Map<String, PlayStat> = emptyMap(),
    val downloads: Map<String, Download> = emptyMap(),
    val queue: SavedQueue? = null,
    /** Newest first. */
    val artists: List<FavoriteArtist> = emptyList(),
) {
    fun songs(ids: List<String>): List<Song> = ids.mapNotNull(songs::get)
    fun isDownloaded(id: String) = downloads[id]?.state == DownloadState.DONE
    /** The songs kept here, by any of the artists `credits` says yes to: liked, in a playlist or downloaded. */
    fun kept(credits: (String) -> Boolean): List<Song> = songs((liked + downloaded + lists.flatMap { it.songIds }).distinct()).filter { credits(it.artist) }
    /** Latest first. */
    val downloaded: List<String> get() = downloads.entries.filter { it.value.state == DownloadState.DONE }.sortedByDescending { it.value.at }.map { it.key }
}
