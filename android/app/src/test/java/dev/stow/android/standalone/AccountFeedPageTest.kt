package dev.stow.android.standalone

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** YouTube's Home and Subscriptions pages, read directly: the page shapes of late 2026, made up. */
class AccountFeedPageTest {
    private val now = 1_800_000_000_000L

    @Test fun readsTodaysLockupsInOrder() {
        val page = AccountFeedParser.parse(JSONObject(AccountFeedPages.data()), now)
        assertEquals(listOf("video000001", "members0001", "collab00001", "streamed001", "oldstyle001"), page.videos.map { it.id })
        val first = page.videos.first()
        assertEquals(CHANNEL_A, first.channelId)
        assertEquals("Ay", first.channelTitle)
        assertEquals("First video", first.title)
        assertEquals(754L, first.durationSeconds)
        assertEquals(now - 3 * 86_400_000L, first.publishedAt!!.time)
        assertEquals("https://i.ytimg.com/vi/video000001/hq720.jpg", first.thumbnailUrl)
        assertFalse(first.isMembersOnly)
        assertEquals("https://yt3.ggpht.com/a-big", page.avatars[CHANNEL_A])
    }

    @Test fun badgesAndCollaborations() {
        val videos = AccountFeedParser.parse(JSONObject(AccountFeedPages.data()), now).videos.associateBy { it.id }
        assertTrue(videos.getValue("members0001").isMembersOnly)
        // A video by two channels belongs to the first.
        assertEquals(CHANNEL_B, videos.getValue("collab00001").channelId)
        assertEquals("Bee", videos.getValue("collab00001").channelTitle)
        val streamed = videos.getValue("streamed001")
        assertTrue(streamed.isPastStream)
        assertEquals(now - 2 * 3_600_000L, streamed.publishedAt!!.time)
        val old = videos.getValue("oldstyle001")
        assertEquals(CHANNEL_B, old.channelId)
        assertEquals(3723L, old.durationSeconds)
        assertEquals(now - 30 * 86_400_000L, old.publishedAt!!.time)
    }

    @Test fun agesAndLengths() {
        assertEquals(5 * 60_000L, AccountFeedParser.ageMs("5 minutes ago"))
        assertEquals(86_400_000L, AccountFeedParser.ageMs("1 day ago"))
        assertEquals(2 * 7 * 86_400_000L, AccountFeedParser.ageMs("2w ago"))
        assertEquals(3 * 30 * 86_400_000L, AccountFeedParser.ageMs("3mo ago"))
        assertEquals(4 * 3_600_000L, AccountFeedParser.ageMs("Streamed 4h ago"))
        assertNull(AccountFeedParser.ageMs("669 watching"))
        assertEquals(59L, AccountFeedParser.durationSeconds("0:59"))
        assertEquals(3723L, AccountFeedParser.durationSeconds("1:02:03"))
        assertNull(AccountFeedParser.durationSeconds("LIVE"))
    }

    @Test fun readsBothPagesWithTheCookies() = runBlocking {
        val web = FakeWeb()
        web.set(AccountFeedReader.HOME_URL, AccountFeedPages.html())
        web.set(AccountFeedReader.SUBSCRIPTIONS_URL, AccountFeedPages.html())
        val feeds = AccountFeedReader(web) { now }.read(fixture("fake-cookies.txt"))
        assertEquals(5, feeds.recommended.size)
        assertEquals(5, feeds.subscriptions.size)
        assertEquals(setOf(AccountFeedReader.HOME_URL, AccountFeedReader.SUBSCRIPTIONS_URL), web.requests.toSet())
    }

    @Test fun signedOutAndSlowDownAreTold() = runBlocking {
        val web = FakeWeb()
        web.set(AccountFeedReader.HOME_URL, AccountFeedPages.html(loggedIn = false))
        web.set(AccountFeedReader.SUBSCRIPTIONS_URL, AccountFeedPages.html(loggedIn = false))
        assertTrue(runCatching { AccountFeedReader(web) { now }.read(fixture("fake-cookies.txt")) }.exceptionOrNull() is SignedOutByYouTube)
        web.set(AccountFeedReader.HOME_URL, "", status = 429)
        web.set(AccountFeedReader.SUBSCRIPTIONS_URL, AccountFeedPages.html())
        assertTrue(runCatching { AccountFeedReader(web) { now }.read(fixture("fake-cookies.txt")) }.exceptionOrNull() is SlowDown)
    }

    @Test fun aFreshPageKeepsTheOlderEntriesBelowIt() {
        fun v(id: String) = dev.stow.android.data.Video(id, CHANNEL_A, "Ay", id, null, null, false)
        val merged = AccountFeedMerge.merge(listOf(v("new"), v("b")), listOf(v("b"), v("c"), v("d")), limit = 3)
        assertEquals(listOf("new", "b", "c"), merged.map { it.id })
    }
}

/** A made-up ytInitialData with every kind of entry the parser meets, and a page around it. */
object AccountFeedPages {
    private fun lockup(id: String, title: String, parts: String, badges: String = """{"thumbnailBadgeViewModel":{"text":"12:34","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_DEFAULT"}}""",
                       image: String = avatar("https://yt3.ggpht.com/a"), rowBadges: String = "", type: String = "LOCKUP_CONTENT_TYPE_VIDEO") = """
        {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"$id","contentType":"$type",
          "contentImage":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://i.ytimg.com/vi/$id/small.jpg","width":360},{"url":"https://i.ytimg.com/vi/$id/hq720.jpg","width":720}]},
            "overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[$badges]}}]}},
          "metadata":{"lockupMetadataViewModel":{"title":{"content":"$title"},"image":$image,
            "metadata":{"contentMetadataViewModel":{"metadataRows":[{${if (rowBadges.isNotEmpty()) "\"badges\":[$rowBadges]," else ""}"metadataParts":[$parts]}]}}}}}}}}"""

    private fun avatar(url: String) = """{"decoratedAvatarViewModel":{"avatar":{"avatarViewModel":{"image":{"sources":[{"url":"$url","width":68},{"url":"$url-big","width":176}]}}}}}"""

    private fun channel(name: String, id: String) =
        """{"text":{"content":"$name","commandRuns":[{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"$id"}}}}]}}"""

    private fun age(short: String, long: String) = """{"text":{"content":"$short"},"accessibilityLabel":"$long"}"""

    fun data(): String = """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":[
        ${lockup("video000001", "First video", "${channel("Ay", CHANNEL_A)},{\"text\":{\"content\":\"11K\"},\"accessibilityLabel\":\"11 thousand views\"},${age("3d ago", "3 days ago")}")},
        {"adSlotRenderer":{"fulfillmentContent":{"fulfilledLayout":{"lockupViewModel":{"contentId":"adverts0001","contentType":"LOCKUP_CONTENT_TYPE_VIDEO","metadata":{"lockupMetadataViewModel":{"title":{"content":"An ad"}}}}}}}},
        ${lockup("members0001", "For members", "${channel("Ay", CHANNEL_A)},${age("1d ago", "1 day ago")}", rowBadges = """{"badgeViewModel":{"badgeText":"Members only","badgeStyle":"BADGE_MEMBERS_ONLY"}}""")},
        ${lockup("livenow0001", "Live now", "${channel("Ay", CHANNEL_A)},{\"text\":{\"content\":\"669 watching\"}}", badges = """{"thumbnailBadgeViewModel":{"text":"LIVE","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE"}}""")},
        ${lockup("ashort00001", "A Short", "${channel("Ay", CHANNEL_A)},${age("1d ago", "1 day ago")}", badges = """{"thumbnailBadgeViewModel":{"text":"0:45","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_DEFAULT"}}""")},
        ${lockup("PLaplaylist", "A playlist", "${channel("Ay", CHANNEL_A)}", type = "LOCKUP_CONTENT_TYPE_PLAYLIST")},
        ${lockup("collab00001", "Together", "{\"text\":{\"content\":\"Bee\"}},{\"text\":{\"content\":\"and Ay\"}},${age("1d ago", "1 day ago")}",
                 image = """{"avatarStackViewModel":{"avatars":[{"avatarViewModel":{"image":{"sources":[{"url":"https://yt3.ggpht.com/b","width":68}]}}}],
                   "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"showDialogCommand":{"panelLoadingStrategy":{"inlineContent":{"dialogViewModel":{"customContent":{"listViewModel":{"listItems":[
                     {"listItemViewModel":{"title":{"content":"Bee"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"$CHANNEL_B"}}}}}}},
                     {"listItemViewModel":{"title":{"content":"Ay"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"$CHANNEL_A"}}}}}}}
                   ]}}}}}}}}}}}}""")},
        ${lockup("streamed001", "Was live", "${channel("Ay", CHANNEL_A)},${age("Streamed 2h ago", "Streamed 2 hours ago")}")},
        ${lockup("video000001", "First video again", "${channel("Ay", CHANNEL_A)},${age("3d ago", "3 days ago")}")},
        {"richItemRenderer":{"content":{"shortsLockupViewModel":{"entityId":"shorts-shelf-item-ashort00002"}}}},
        {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"oldstyle001","title":{"runs":[{"text":"Old style"}]},
          "ownerText":{"runs":[{"text":"Bee","navigationEndpoint":{"browseEndpoint":{"browseId":"$CHANNEL_B"}}}]},
          "publishedTimeText":{"simpleText":"1 month ago"},"lengthText":{"simpleText":"1:02:03"},
          "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/oldstyle001/hqdefault.jpg","width":480}]}}}}}
    ]}}}}]}}}""".replace("\n", " ")

    fun html(loggedIn: Boolean = true) =
        """<html><script>ytcfg.set({"LOGGED_IN":$loggedIn,"INNERTUBE_CLIENT_VERSION":"2.20261201"});</script><script>var ytInitialData = ${data()};</script></html>"""
}
