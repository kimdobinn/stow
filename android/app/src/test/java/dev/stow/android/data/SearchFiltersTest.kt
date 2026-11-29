package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFiltersTest {
    private fun sp(date: SearchFilters.UploadDate = SearchFilters.UploadDate.ANY, length: SearchFilters.Length = SearchFilters.Length.ANY,
                   sort: SearchFilters.Sort = SearchFilters.Sort.RELEVANCE) = SearchFilters(date, length, sort).sp

    @Test fun nothingPickedIsYouTubesVideosOnlyFilter() {
        // What YouTube's own "Videos" chip (and yt-dlp's ytsearch) sends.
        assertEquals("EgIQAQ==", sp())
        assertTrue(SearchFilters().isDefault)
        assertFalse(SearchFilters(sort = SearchFilters.Sort.VIEW_COUNT).isDefault)
    }

    @Test fun uploadDatesAreYouTubesValues() {
        assertEquals("EgQIAhAB", sp(date = SearchFilters.UploadDate.TODAY))
        assertEquals("EgQIAxAB", sp(date = SearchFilters.UploadDate.THIS_WEEK))
        assertEquals("EgQIBBAB", sp(date = SearchFilters.UploadDate.THIS_MONTH))
        assertEquals("EgQIBRAB", sp(date = SearchFilters.UploadDate.THIS_YEAR))
    }

    @Test fun lengthsAreYouTubesValues() {
        assertEquals("EgQQARgB", sp(length = SearchFilters.Length.UNDER_4))
        assertEquals("EgQQARgD", sp(length = SearchFilters.Length.BETWEEN_4_AND_20))
        assertEquals("EgQQARgC", sp(length = SearchFilters.Length.OVER_20))
    }

    @Test fun sortOrdersAreYouTubesValues() {
        assertEquals("CAISAhAB", sp(sort = SearchFilters.Sort.UPLOAD_DATE))
        assertEquals("CAMSAhAB", sp(sort = SearchFilters.Sort.VIEW_COUNT))
    }

    @Test fun everythingTogether() {
        // Today's videos, newest first (the value YouTube's site makes for it).
        assertEquals("CAISBAgCEAE=", sp(date = SearchFilters.UploadDate.TODAY, sort = SearchFilters.Sort.UPLOAD_DATE))
        assertEquals("CAMSBggFEAEYAg==", sp(SearchFilters.UploadDate.THIS_YEAR, SearchFilters.Length.OVER_20, SearchFilters.Sort.VIEW_COUNT))
    }

    @Test fun theResultsPageEscapesTheQueryAndSp() {
        val url = SearchFilters(SearchFilters.UploadDate.TODAY, sort = SearchFilters.Sort.UPLOAD_DATE).resultsUrl("lo-fi & chill/beats")
        assertEquals("https://www.youtube.com/results?search_query=lo-fi%20%26%20chill%2Fbeats&sp=CAISBAgCEAE%3D", url)
    }

    @Test fun lengthsAreListedInYouTubesOrder() {
        assertEquals(listOf("Any length", "Under 4 minutes", "4–20 minutes", "Over 20 minutes"), SearchFilters.Length.entries.map { it.label })
    }

}
