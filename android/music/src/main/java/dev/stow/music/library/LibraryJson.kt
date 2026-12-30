package dev.stow.music.library

import org.json.JSONArray
import org.json.JSONObject

/** The library's file. Unknown fields are ignored and missing ones empty, so older and newer versions read it. */
object LibraryJson {
    fun encode(state: LibraryState): String = JSONObject()
        .put("version", 1)
        .put("songs", array(state.songs.values, ::song))
        .put("liked", JSONArray(state.liked))
        .put("lists", array(state.lists) {
            JSONObject().put("id", it.id).put("name", it.name).put("songs", JSONArray(it.songIds)).put("createdAt", it.createdAt).put("sourceId", it.sourceId)
        })
        .put("recent", JSONArray(state.recent))
        .put("stats", array(state.stats.entries) { (id, stat) ->
            JSONObject().put("id", id).put("plays", stat.plays).put("skips", stat.skips).put("last", stat.lastPlayed)
        })
        .put("downloads", array(state.downloads.entries) { (id, d) ->
            JSONObject().put("id", id).put("state", d.state.name).put("bytes", d.bytes).put("at", d.at).put("error", d.error)
        })
        .put("artists", array(state.artists, ::artist))
        .put("queue", state.queue?.let {
            JSONObject().put("ids", JSONArray(it.ids)).put("original", JSONArray(it.original)).put("index", it.index)
                .put("position", it.positionMs).put("shuffled", it.shuffled).put("source", it.source).put("from", it.from)
        })
        .toString()

    fun decode(text: String): LibraryState {
        val o = JSONObject(text)
        val songs = o.optJSONArray("songs").objects().mapNotNull(::song).associateBy { it.id }
        fun known(ids: List<String>) = ids.filter { it in songs }.distinct()
        return LibraryState(
            songs = songs,
            liked = known(o.optJSONArray("liked").strings()),
            lists = o.optJSONArray("lists").objects().map {
                SongList(it.getString("id"), it.optString("name"), known(it.optJSONArray("songs").strings()), it.optLong("createdAt"), it.text("sourceId"))
            },
            recent = known(o.optJSONArray("recent").strings()),
            stats = o.optJSONArray("stats").objects().associate { it.getString("id") to PlayStat(it.optInt("plays"), it.optInt("skips"), it.optLong("last")) },
            downloads = o.optJSONArray("downloads").objects().mapNotNull {
                val state = DownloadState.entries.firstOrNull { s -> s.name == it.optString("state") } ?: return@mapNotNull null
                it.getString("id") to Download(state, it.optLong("bytes"), it.optLong("at"), it.text("error"))
            }.toMap().filterKeys { it in songs },
            queue = o.optJSONObject("queue")?.let {
                val ids = known(it.optJSONArray("ids").strings())
                if (ids.isEmpty()) null
                else SavedQueue(ids, known(it.optJSONArray("original").strings()), it.optInt("index").coerceIn(ids.indices), it.optLong("position"), it.optBoolean("shuffled"), it.optString("source"), it.text("from"))
            },
            artists = o.optJSONArray("artists").objects().mapNotNull(::artist),
        )
    }

    fun artist(a: FavoriteArtist): JSONObject = JSONObject().put("name", a.name).put("channel", a.channel).put("art", a.artUrl).put("song", a.songId)
    fun artist(o: JSONObject): FavoriteArtist? = o.text("name")?.let { FavoriteArtist(it, o.text("channel"), o.text("art"), o.optString("song")) }
    fun song(s: Song): JSONObject = JSONObject().put("id", s.id).put("title", s.title).put("artist", s.artist).put("ms", s.durationMs).put("official", s.official)
    fun song(o: JSONObject): Song? = o.optString("id").ifEmpty { null }?.let { Song(it, o.optString("title"), o.optString("artist"), o.optLong("ms"), if (o.has("official")) o.optBoolean("official") else null) }
    fun songs(list: List<Song>): JSONArray = array(list, ::song)
    fun songs(a: JSONArray?): List<Song> = a.objects().mapNotNull(::song)

    private fun <T> array(items: Collection<T>, encode: (T) -> JSONObject) = JSONArray().also { a -> items.forEach { a.put(encode(it)) } }
    private fun JSONObject.text(key: String) = optString(key).takeIf { has(key) && !isNull(key) && it.isNotEmpty() }
    private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()
    private fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
}
