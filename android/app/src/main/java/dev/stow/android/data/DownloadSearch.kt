package dev.stow.android.data

import java.text.Normalizer

/**
 * Search within Downloads: as you type, the downloads whose title or channel name holds every
 * word of the query, ignoring case and accents. It never reaches YouTube (that's the Search on
 * the other tabs).
 */
object DownloadSearch {
    fun matches(item: VideoItem, query: String): Boolean {
        val words = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val text = fold(item.video.title + " " + item.video.channelTitle)
        return words.all { it in text }
    }

    /**
     * Lower case without accents. NFKD also splits Hangul syllables into their letters, so a
     * syllable still being typed ("안녀", or "안ㄴ") already matches "안녕".
     */
    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase()
}
