package dev.stow.music.youtube

/**
 * A song's title and artist out of a video's title and channel: "[MV] IU(아이유) _ Through the Night(밤편지)"
 * on "1theK" is Through the Night(밤편지) by IU(아이유). When a title says nothing of an artist, the channel is it.
 */
object SongTitle {
    data class Parts(val title: String, val artist: String)

    /** Words that say what kind of video it is, not what song. */
    private const val KIND = """official|music\s*video|m\s*/\s*v|\bmv\b|\baudio\b|lyrics?|lyric\s*video|visuali[sz]er|\b4k\b|\bhd\b|\bhq\b|color\s*coded|가사|자막|뮤직비디오|뮤비|음원|고음질|공식"""
    private val bracketed = Regex("""\s*[\[(【〔「]\s*[^\[\]()【】〔〕「」]*(?:$KIND)[^\[\]()【】〔〕「」]*[\])】〕」]\s*""", RegexOption.IGNORE_CASE)
    private val trailing = Regex("""[\s|/·,\-]*(?:official\s*)?(?:music\s*video|lyric\s*video|m\s*/\s*v|\bmv\b|\baudio\b|\bvideo\b|\blyrics?\b|가사|뮤직비디오|\bofficial\b)\s*$""", RegexOption.IGNORE_CASE)
    /** "NewJeans (뉴진스) 'Ditto' Official MV". */
    private val quoted = Regex("""^(.{1,60}?)\s*[‘'“"「](.{1,80}?)[’'”"」](?=\s|$|\(|\[)(.*)$""")
    private val separator = Regex("""\s+[-–—_]\s+|\s*–\s*""")
    /** "[KPOP IN PUBLIC | ONE TAKE]" before the title. */
    private val leading = Regex("""^(?:\s*[\[【][^\]】]*[\]】])+\s*(?=\S)""")

    fun parse(title: String, channel: String): Parts {
        val by = artistOf(channel)
        // YouTube's own song pages ("IU - Topic"): the title is the song's already.
        if (isTopic(channel)) return Parts(title.trim(), by)
        val clean = clean(title)
        // Not one inside brackets: "Song (Artist - Remix)".
        val dash = separator.findAll(clean).firstOrNull { match -> clean.take(match.range.first).let { it.count { c -> c in "([" } <= it.count { c -> c in ")]" } } }
        if (dash != null && dash.range.first > 0) {
            val left = clean.substring(0, dash.range.first).trim()
            val right = clean.substring(dash.range.last + 1).trim()
            if (left.isNotEmpty() && right.isNotEmpty()) {
                val song = unquote(clean(right))
                // "밤편지 - 아이유" on the artist's own channel.
                return if (same(song, by) && !same(left, by)) Parts(unquote(left), song) else Parts(song, left)
            }
        }
        quoted.find(clean)?.let { match ->
            val artist = match.groupValues[1].trim().trimEnd('-', '_', '|', ':').trim()
            val song = match.groupValues[2].trim()
            if (artist.isNotEmpty() && song.isNotEmpty()) return Parts(song, artist)
        }
        return Parts(unquote(clean).ifEmpty { title.trim() }, by)
    }

    /** One of YouTube's own song pages. It writes the name in the language it's asked in. */
    fun isTopic(channel: String) = TOPIC.containsMatchIn(channel)
    private val TOPIC = Regex("""\s+-\s+(?:Topic|주제)$""")
    /** What a channel's named after in brackets: "[IU Official]". */
    private val NAMED = Regex("""[\[(]([^\])]*?)\s*\bofficial\b[^\])]*[\])]""", RegexOption.IGNORE_CASE)

    /** "IU - Topic", "IUVEVO", "이지금 [IU Official]" → "IU". */
    fun artistOf(channel: String): String =
        NAMED.find(channel)?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: channel.replace(TOPIC, "").removeSuffix("VEVO").replace(Regex("""\s*[\[(][^\])]*official[^\])]*[\])]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+official(\s+channel)?$""", RegexOption.IGNORE_CASE), "").trim().ifEmpty { channel.trim() }

    private fun clean(title: String): String {
        var text = title
        repeat(3) { text = bracketed.replace(text, " ").trim() }
        text = leading.replace(text, "").trim()
        // What comes after a " | " is something else: a series, a film, a hashtag.
        text = text.split(Regex("""\s+\|\s+|\s*//""")).firstOrNull { it.isNotBlank() }?.trim() ?: text
        repeat(2) { text = trailing.replace(text, "").trim() }
        return text.replace(Regex("""\s{2,}"""), " ").trim().ifEmpty { title.trim() }
    }

    /** "'BAD'", "‘기립 (GiiiRIP)’ FILM" → what's between the quotes; anything else as it is. */
    private fun unquote(text: String): String = LEADING_QUOTE.find(text)?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: text
    private val LEADING_QUOTE = Regex("""^[‘'“"](.{1,80}?)[’'”"](?=\s|$|\(|\[)""")

    private fun same(a: String, b: String): Boolean {
        fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val (x, y) = plain(a) to plain(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || (x.length >= 2 && y.length >= 2 && (x in y || y in x)))
    }
}
