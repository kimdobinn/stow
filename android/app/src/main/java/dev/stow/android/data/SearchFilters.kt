package dev.stow.android.data

import java.net.URLEncoder
import java.util.Base64

/**
 * The search results screen's filter chips, as YouTube's own filters: YouTube reads them from the
 * results page's `sp` parameter, and yt-dlp lists that page like any other.
 *
 * `sp` is a small protobuf, base64-encoded: field 1 is the sort order, field 2 the filters
 * (1 upload date, 2 type, 3 length). Results are always videos only (type 1), as `ytsearch` asks.
 */
data class SearchFilters(
    val uploadDate: UploadDate = UploadDate.ANY,
    val length: Length = Length.ANY,
    val sort: Sort = Sort.RELEVANCE,
) {
    enum class UploadDate(val code: Int, val label: String) {
        ANY(0, "Any time"), TODAY(2, "Today"), THIS_WEEK(3, "This week"), THIS_MONTH(4, "This month"), THIS_YEAR(5, "This year"),
    }

    /** In the order YouTube lists them. YouTube's numbers: "short" is 1, "long" 2 and the middle one, added later, 3. */
    enum class Length(val code: Int, val label: String) {
        ANY(0, "Any length"), UNDER_4(1, "Under 4 minutes"), BETWEEN_4_AND_20(3, "4–20 minutes"), OVER_20(2, "Over 20 minutes"),
    }

    enum class Sort(val code: Int, val label: String) {
        RELEVANCE(0, "Relevance"), UPLOAD_DATE(2, "Upload date"), VIEW_COUNT(3, "View count"),
    }

    /** Nothing picked: a plain search (yt-dlp's `ytsearch`). */
    val isDefault: Boolean get() = this == SearchFilters()

    /** YouTube's `sp` value (before URL encoding), e.g. "CAISBAgCEAE=" for today's videos, newest first. */
    val sp: String
        get() {
            val filters = ArrayList<Int>()
            if (uploadDate != UploadDate.ANY) filters += listOf(0x08, uploadDate.code)
            filters += listOf(0x10, 0x01)
            if (length != Length.ANY) filters += listOf(0x18, length.code)
            val message = ArrayList<Int>()
            if (sort != Sort.RELEVANCE) message += listOf(0x08, sort.code)
            message += listOf(0x12, filters.size) + filters
            return Base64.getEncoder().encodeToString(ByteArray(message.size) { message[it].toByte() })
        }

    /** The results page yt-dlp lists for `query` with these filters. */
    fun resultsUrl(query: String): String =
        "https://www.youtube.com/results?search_query=${escape(query)}&sp=${escape(sp)}"

    private fun escape(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}
