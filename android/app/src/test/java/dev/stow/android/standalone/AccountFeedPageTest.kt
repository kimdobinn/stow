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
        assertEquals(11_000L, first.viewCount)
        assertNull("not every video says", page.videos[1].viewCount)
        assertEquals(1_234L, page.videos.last().viewCount)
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

    @Test fun views() {
        fun views(text: String) = AccountFeedParser.viewCount(text)
        assertEquals(11_000L, views("11 thousand views"))
        assertEquals(2_600_000L, views("2.6 million views"))
        assertEquals(1_300_000_000L, views("1.3B views"))
        assertEquals(1_234_567L, views("1,234,567 views"))
        assertEquals(950L, views("950 views"))
        assertEquals(1L, views("1 view"))
        assertEquals(0L, views("No views"))
        for (other in listOf("669 watching", "3 days ago", "11K", "A channel of views", "")) assertNull(other, views(other))
    }

    @Test fun readsBothPagesWithTheCookies() = runBlocking {
        val web = FakeWeb()
        web.set(AccountFeedReader.HOME_URL, AccountFeedPages.html())
        web.set(AccountFeedReader.SUBSCRIPTIONS_URL, AccountFeedPages.html())
        val reader = AccountFeedReader(web) { now }
        assertEquals(5, reader.read(FeedPages.Feed.HOME, fixture("fake-cookies.txt")).videos.size)
        assertEquals("only the page asked for", listOf(AccountFeedReader.HOME_URL), web.requests)
        assertEquals(5, reader.read(FeedPages.Feed.SUBSCRIPTIONS, fixture("fake-cookies.txt")).videos.size)
        assertEquals(listOf(AccountFeedReader.HOME_URL, AccountFeedReader.SUBSCRIPTIONS_URL), web.requests)
    }

    @Test fun signedOutAndSlowDownAreTold() = runBlocking {
        val web = FakeWeb()
        suspend fun error() = runCatching { AccountFeedReader(web) { now }.read(FeedPages.Feed.HOME, fixture("fake-cookies.txt")) }.exceptionOrNull()
        web.set(AccountFeedReader.HOME_URL, AccountFeedPages.html(loggedIn = false))
        assertTrue(error() is SignedOutByYouTube)
        web.set(AccountFeedReader.HOME_URL, "", status = 429)
        assertTrue(error() is SlowDown)
    }

    @Test fun theNextPagesTokenIsTheLastContinuation() {
        assertEquals("next-1", AccountFeedParser.parse(JSONObject(AccountFeedPages.data()), now).next)
        val more = AccountFeedParser.parse(JSONObject(AccountFeedPages.more(listOf("abcdefghijk"), "next-2")), now)
        assertEquals(listOf("abcdefghijk"), more.videos.map { it.id })
        assertEquals("next-2", more.next)
        assertNull(AccountFeedParser.parse(JSONObject(AccountFeedPages.more(listOf("abcdefghijk"), null)), now).next)
    }

    @Test fun nextPagesAskTheBrowseApiWithThePagesClient() = runBlocking {
        val web = PagedWeb()
        val next = AccountFeedReader(web) { now }.read(FeedPages.Feed.HOME, fixture("fake-cookies.txt")).next!!
        assertEquals("next-1", next.token)
        assertFalse(next.config.has("BIG"))
        web.pages["next-1"] = AccountFeedPages.more(listOf("more0000001", "more0000002"), "next-2")
        val more = AccountFeedReader(web) { now }.more(next)
        assertEquals(listOf("more0000001", "more0000002"), more.videos.map { it.id })
        assertEquals("next-2", more.next!!.token)
        val (body, headers) = web.posts.single()
        assertEquals("next-1", JSONObject(body).getString("continuation"))
        assertEquals("WEB", JSONObject(body).getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertTrue(headers.getValue("Authorization").startsWith("SAPISIDHASH "))
        assertEquals("2.20261201", headers["X-Youtube-Client-Version"])
    }

    @Test fun feedPagesGoOnUntilYouTubeHasNoMore() = runBlocking {
        val web = PagedWeb()
        val reader = AccountFeedReader(web) { now }
        val pages = FeedPages(reader)
        val first = reader.read(FeedPages.Feed.HOME, fixture("fake-cookies.txt"))
        val shown = first.videos.mapTo(HashSet()) { it.id }
        // Nothing to ask before the first pages are read.
        assertFalse(pages.loadMore(FeedPages.Feed.HOME, shown))
        pages.start(FeedPages.Feed.HOME, first.next)
        pages.start(FeedPages.Feed.SUBSCRIPTIONS, reader.read(FeedPages.Feed.SUBSCRIPTIONS, fixture("fake-cookies.txt")).next)
        assertEquals(setOf(FeedPages.Feed.HOME, FeedPages.Feed.SUBSCRIPTIONS), pages.state.value.hasMore)
        // Repeats and members-only videos are skipped; a page with nothing new is passed over.
        web.pages["next-1"] = AccountFeedPages.more(listOf("video000001", "membersonlm"), "next-2")
        web.pages["next-2"] = AccountFeedPages.more(listOf("more0000001", "more0000002"), "next-3")
        assertTrue(pages.loadMore(FeedPages.Feed.HOME, shown))
        assertEquals(listOf("more0000001", "more0000002"), pages.state.value.more.recommended.map { it.id })
        web.pages["next-3"] = AccountFeedPages.more(listOf("more0000002", "more0000003"), null)
        assertTrue(pages.loadMore(FeedPages.Feed.HOME, shown))
        assertEquals(listOf("more0000001", "more0000002", "more0000003"), pages.state.value.more.recommended.map { it.id })
        assertEquals(setOf(FeedPages.Feed.SUBSCRIPTIONS), pages.state.value.hasMore)
        assertFalse(pages.loadMore(FeedPages.Feed.HOME, shown))
        val joined = FeedPages.joined(dev.stow.android.data.YouTubeFeeds(first.videos, emptyList()), pages.state.value.more)
        assertEquals(first.videos.map { it.id } + listOf("more0000001", "more0000002", "more0000003"), joined.recommended.map { it.id })
        pages.clear()
        assertTrue(pages.state.value.more.isEmpty)
        assertTrue(pages.state.value.hasMore.isEmpty())
    }

    @Test fun aScrolledListKeepsItsPlaceWhenTheFirstPageIsReadAgain() = runBlocking {
        val web = PagedWeb()
        val reader = AccountFeedReader(web) { now }
        val pages = FeedPages(reader)
        val feed = FeedPages.Feed.SUBSCRIPTIONS
        suspend fun readAgain() = pages.start(feed, reader.read(feed, fixture("fake-cookies.txt")).next)
        readAgain()
        web.pages["next-1"] = AccountFeedPages.more(listOf("more0000001"), "next-2")
        web.pages["next-2"] = AccountFeedPages.more(listOf("more0000002"), "next-3")
        web.pages["next-3"] = AccountFeedPages.more(listOf("more0000003"), null)
        assertTrue(pages.loadMore(feed, emptySet()))
        // A minute later: the third page comes next, not the second again.
        readAgain()
        assertTrue(pages.loadMore(feed, emptySet()))
        assertEquals("next-2", JSONObject(web.posts.last().first).getString("continuation"))
        readAgain()
        assertTrue(pages.loadMore(feed, emptySet()))
        assertEquals(listOf("more0000001", "more0000002", "more0000003"), pages.state.value.more.subscriptions.map { it.id })
        // And the end stays the end.
        readAgain()
        assertTrue(pages.state.value.hasMore.isEmpty())
    }

    @Test fun aFailedPageCanBeTriedAgain() = runBlocking {
        val web = PagedWeb()
        val reader = AccountFeedReader(web) { now }
        val pages = FeedPages(reader)
        pages.start(FeedPages.Feed.SUBSCRIPTIONS, reader.read(FeedPages.Feed.SUBSCRIPTIONS, fixture("fake-cookies.txt")).next)
        assertFalse(pages.loadMore(FeedPages.Feed.SUBSCRIPTIONS, emptySet()))
        assertEquals(setOf(FeedPages.Feed.SUBSCRIPTIONS), pages.state.value.failed)
        web.pages["next-1"] = AccountFeedPages.more(listOf("more0000001"), null)
        assertTrue(pages.loadMore(FeedPages.Feed.SUBSCRIPTIONS, emptySet()))
        assertTrue(pages.state.value.failed.isEmpty())
        assertEquals(listOf("more0000001"), pages.state.value.more.subscriptions.map { it.id })
    }

    /** Home and Subscriptions' first pages, and browse continuations answered by their token (404 for an unknown one). */
    private class PagedWeb : WebClient {
        val pages = HashMap<String, String>()
        val posts = mutableListOf<Pair<String, Map<String, String>>>()
        override suspend fun get(url: String, headers: Map<String, String>) = WebResponse(200, AccountFeedPages.html(), url)
        override suspend fun post(url: String, body: String, headers: Map<String, String>): WebResponse {
            posts += body to headers
            val page = pages[JSONObject(body).optString("continuation")]
            return if (page != null) WebResponse(200, page, url) else WebResponse(404, "", url)
        }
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
          "publishedTimeText":{"simpleText":"1 month ago"},"viewCountText":{"simpleText":"1,234 views"},"lengthText":{"simpleText":"1:02:03"},
          "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/oldstyle001/hqdefault.jpg","width":480}]}}}}},
        ${next("next-1")}
    ]}}}}]}},
    "header":{"pageHeaderRenderer":{"content":{"showEngagementPanelEndpoint":{"engagementPanel":{"itemSectionRenderer":{"contents":[${next("header-1")}]}}}}}}}""".replace("\n", " ")

    private fun next(token: String) = """{"continuationItemRenderer":{"trigger":"CONTINUATION_TRIGGER_ON_ITEM_SHOWN","continuationEndpoint":{"continuationCommand":{"token":"$token","request":"CONTINUATION_REQUEST_TYPE_BROWSE"}}}}"""

    /** A browse continuation's answer: the next videos (ids ending in "m" are members-only), and the token after them. */
    fun more(ids: List<String>, token: String?): String = """{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[
        ${(ids.map { id -> lockup(id, "Video $id", "${channel("Ay", CHANNEL_A)},${age("1d ago", "1 day ago")}",
                                  rowBadges = if (id.endsWith("m")) """{"badgeViewModel":{"badgeStyle":"BADGE_MEMBERS_ONLY"}}""" else "") } +
           listOfNotNull(token?.let(::next))).joinToString(",")}
    ]}}]}""".replace("\n", " ")

    fun html(loggedIn: Boolean = true) =
        """<html><script>ytcfg.set({"LOGGED_IN":$loggedIn,"INNERTUBE_CLIENT_VERSION":"2.20261201","INNERTUBE_CONTEXT":{"client":{"clientName":"WEB"}},"SESSION_INDEX":0,"BIG":"not sent"});</script><script>var ytInitialData = ${data()};</script></html>"""
}
