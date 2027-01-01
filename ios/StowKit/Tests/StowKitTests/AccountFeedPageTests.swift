import Foundation
import Testing
@testable import StowKit

private let channelA = "UC" + String(repeating: "a", count: 22)
private let channelB = "UC" + String(repeating: "b", count: 22)

/// YouTube's Home and Subscriptions pages, read directly: the page shapes of late 2026, made up.
@Suite struct AccountFeedPageTests {
    let now = Date(timeIntervalSince1970: 1_800_000_000)

    @Test func readsTodaysLockupsInOrder() throws {
        let page = try AccountFeedParser.parse(Data(AccountFeedPages.data().utf8), now: now)
        #expect(page.videos.map(\.id) == ["video000001", "members0001", "collab00001", "streamed001", "oldstyle001"])
        let first = try #require(page.videos.first)
        #expect(first.channelId == channelA)
        #expect(first.channelTitle == "Ay")
        #expect(first.title == "First video")
        #expect(first.durationSeconds == 754)
        #expect(first.viewCount == 11_000)
        #expect(page.videos[1].viewCount == nil)
        #expect(page.videos.last?.viewCount == 1_234)
        #expect(first.publishedAt == now.addingTimeInterval(-3 * 86_400))
        #expect(first.thumbnailURL == "https://i.ytimg.com/vi/video000001/hq720.jpg")
        #expect(!first.isMembersOnly)
        #expect(page.avatars[channelA] == "https://yt3.ggpht.com/a-big")
    }

    @Test func badgesAndCollaborations() throws {
        let videos = Dictionary(uniqueKeysWithValues: try AccountFeedParser.parse(Data(AccountFeedPages.data().utf8), now: now).videos.map { ($0.id, $0) })
        #expect(videos["members0001"]?.isMembersOnly == true)
        // A video by two channels belongs to the first.
        #expect(videos["collab00001"]?.channelId == channelB)
        #expect(videos["collab00001"]?.channelTitle == "Bee")
        let streamed = try #require(videos["streamed001"])
        #expect(streamed.isPastStream)
        #expect(streamed.publishedAt == now.addingTimeInterval(-2 * 3600))
        let old = try #require(videos["oldstyle001"])
        #expect(old.channelId == channelB)
        #expect(old.durationSeconds == 3723)
        #expect(old.publishedAt == now.addingTimeInterval(-30 * 86_400))
    }

    @Test func agesAndLengths() {
        #expect(AccountFeedParser.ageSeconds("5 minutes ago") == TimeInterval(5 * 60))
        #expect(AccountFeedParser.ageSeconds("1 day ago") == 86_400)
        #expect(AccountFeedParser.ageSeconds("2w ago") == TimeInterval(2 * 7 * 86_400))
        #expect(AccountFeedParser.ageSeconds("3mo ago") == TimeInterval(3 * 30 * 86_400))
        #expect(AccountFeedParser.ageSeconds("Streamed 4h ago") == TimeInterval(4 * 3600))
        #expect(AccountFeedParser.ageSeconds("669 watching") == nil)
        #expect(AccountFeedParser.durationSeconds("0:59") == 59)
        #expect(AccountFeedParser.durationSeconds("1:02:03") == 3723)
        #expect(AccountFeedParser.durationSeconds("LIVE") == nil)
    }

    @Test func views() {
        #expect(AccountFeedParser.viewCount("11 thousand views") == 11_000)
        #expect(AccountFeedParser.viewCount("2.6 million views") == 2_600_000)
        #expect(AccountFeedParser.viewCount("1.3B views") == 1_300_000_000)
        #expect(AccountFeedParser.viewCount("1,234,567 views") == 1_234_567)
        #expect(AccountFeedParser.viewCount("950 views") == 950)
        #expect(AccountFeedParser.viewCount("1 view") == 1)
        #expect(AccountFeedParser.viewCount("No views") == 0)
        for other in ["669 watching", "3 days ago", "11K", "A channel of views", ""] {
            #expect(AccountFeedParser.viewCount(other) == nil)
        }
    }

    @Test func readsEachPageWithTheCookies() async throws {
        let server = StubServer { request in
            AccountFeed.allCases.map(\.url.path).contains(request.path) ? (200, AccountFeedPages.html()) : (404, "")
        }
        let reader = AccountFeedReader(web: YouTubeWeb(session: server.session))
        for feed in AccountFeed.allCases {
            #expect(try await reader.read(feed, cookies: try fixture("fake-cookies.txt"), now: now).videos.count == 5)
            #expect(server.requests.last?.url == feed.url)
        }
        #expect(server.requests.count == 2)
        #expect(server.requests.allSatisfy { $0.headers["Cookie"]?.contains("LOGIN_INFO=") == true })
    }

    @Test func signedOutAndSlowDownAreTold() async throws {
        let cookies = try fixture("fake-cookies.txt")
        func read(_ status: Int, _ body: String) async throws {
            let server = StubServer { _ in (status, body) }
            _ = try await AccountFeedReader(web: YouTubeWeb(session: server.session)).read(.home, cookies: cookies, now: now)
        }
        await #expect(throws: StandaloneError.auth) { try await read(200, AccountFeedPages.html(loggedIn: false)) }
        await #expect(throws: StandaloneError.rateLimited) { try await read(429, "") }
        await #expect(throws: StandaloneError.server(503)) { try await read(503, "") }
        await #expect(throws: StandaloneError.self) { try await read(200, "<html>nothing here</html>") }
    }

    @Test func aFreshPageKeepsTheOlderEntriesBelowIt() {
        func v(_ id: String) -> Video {
            Video(id: id, channelId: channelA, channelTitle: "Ay", title: id, publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
        }
        let merged = AccountFeedMerge.merge([v("new"), v("b")], [v("b"), v("c"), v("d")], limit: 3)
        #expect(merged.map(\.id) == ["new", "b", "c"])
    }
}

/// YouTube with its two pages, which can be told to answer something else.
@MainActor
final class FeedServer {
    private final class Answers: @unchecked Sendable {
        private let lock = NSLock()
        private var byFeed: [AccountFeed: (Int, String)] = [:]
        subscript(feed: AccountFeed) -> (Int, String)? {
            get { lock.withLock { byFeed[feed] } }
            set { lock.withLock { byFeed[feed] = newValue } }
        }
    }

    private let answers: Answers
    let server: StubServer

    init() throws {
        let answers = Answers()
        self.answers = answers
        server = try StandaloneRepositoryTests.youtubeServer { @Sendable request in
            guard let feed = AccountFeed.allCases.first(where: { $0.url.path == request.path }) else { return nil }
            return answers[feed] ?? (200, AccountFeedPages.html())
        }
    }

    /// Nil: the usual page.
    func answer(_ feed: AccountFeed, _ answer: (Int, String)?) { answers[feed] = answer }

    func reads(_ feed: AccountFeed) -> Int { server.requests.filter { $0.url == feed.url }.count }
}

/// The engine and the Repository reading the pages with the phone's sign-in.
@MainActor
@Suite struct AccountFeedReadingTests {
    /// Signed in, both feeds read, and the clock standing still at `clock.now`.
    final class Clock { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    private func signedIn(_ youtube: FeedServer, following: String? = nil) async throws -> (StandaloneRepositoryTests.Setup, Clock) {
        let setup = try StandaloneRepositoryTests.make(server: youtube.server)
        let engine = setup.repository.standalone
        let clock = Clock()
        engine.now = { clock.now }
        if let following {
            engine.follow(ChannelInfo(id: following, title: "Ay", handle: "@a", avatarURL: "https://a"))
            #expect(await eventually { !engine.isChecking && engine.state.fetchedAt[following] != nil || engine.state.channelErrors[following] != nil })
        }
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(await eventually { engine.state.lastCheck?.trigger == "signIn" && !engine.isChecking })
        return (setup, clock)
    }

    @Test func eachPageIsReadOnItsOwnSchedule() async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube)
        let engine = setup.repository.standalone
        #expect(setup.repository.youtubeFeeds.subscriptions.contains { $0.id == "video000001" })
        // yt-dlp didn't read the feeds.
        #expect(!setup.youtube.flatURLs.contains(":ytsubs"))
        #expect(engine.state.channelAvatars[channelA] == "https://yt3.ggpht.com/a-big")
        #expect(youtube.reads(.home) == 1 && youtube.reads(.subscriptions) == 1)
        // Just read: current, and not read again.
        #expect(await engine.refreshFeed(.subscriptions, fresh: AccountFeed.subscriptions.fresh))
        #expect(youtube.reads(.subscriptions) == 1)
        let start = clock.now
        clock.now += AccountFeed.subscriptions.interval
        #expect(await engine.refreshFeed(.subscriptions, fresh: AccountFeed.subscriptions.fresh))
        #expect(youtube.reads(.home) == 1 && youtube.reads(.subscriptions) == 2)
        #expect(engine.state.accountFeeds?.subscriptionsLoadedAt == clock.now)
        #expect(engine.state.accountFeeds?.homeLoadedAt == start)
        #expect(youtube.server.firebaseRequests.isEmpty)
    }

    @Test func aNewMembersOnlyVideoIsCheckedRightAway() async throws {
        let youtube = try FeedServer()
        youtube.answer(.home, (200, AccountFeedPages.html().replacingOccurrences(of: "members0001", with: "othervideo1")
            .replacingOccurrences(of: "BADGE_MEMBERS_ONLY", with: "BADGE_NONE")))
        youtube.answer(.subscriptions, (200, AccountFeedPages.html().replacingOccurrences(of: "BADGE_MEMBERS_ONLY", with: "BADGE_NONE")
            .replacingOccurrences(of: "members0001", with: "othervideo1")))
        let (setup, clock) = try await signedIn(youtube)
        let engine = setup.repository.standalone
        #expect(engine.state.access("members0001") == nil)
        youtube.answer(.subscriptions, nil)
        clock.now += 60
        #expect(await engine.refreshFeed(.subscriptions, fresh: 30))
        // No channel check in between: it shows as soon as it's known to be watchable.
        #expect(await eventually { engine.state.access("members0001") == .watchable })
        #expect(setup.repository.youtubeFeeds.subscriptions.contains { $0.id == "members0001" })
    }

    @Test func whileOnScreenBothAreReadAgainAndAgain() async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube)
        let repository = setup.repository
        clock.now += 3600
        repository.standalone.now = { clock.now += 60; return clock.now }
        repository.feedInterval = { $0 == .home ? .seconds(60) : .milliseconds(20) }
        repository.setActive(true)
        #expect(await eventually { youtube.reads(.subscriptions) >= 4 })
        // Read once on coming back; its own timer hasn't come round.
        #expect(youtube.reads(.home) == 2)
        repository.setActive(false)
        try await Task.sleep(for: .milliseconds(100))
        let reads = youtube.reads(.subscriptions)
        try await Task.sleep(for: .milliseconds(150))
        #expect(youtube.reads(.subscriptions) == reads)
    }

    @Test func theIntervalsAreAMinuteAndFive() {
        #expect(AccountFeed.subscriptions.interval == 60)
        #expect(AccountFeed.home.interval == 300)
        #expect(AccountFeed.allCases.allSatisfy { $0.fresh < $0.interval })
    }

    @Test func aReadWithNothingNewChangesNothingOnScreen() async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube, following: channelA)
        let repository = setup.repository
        let (feeds, channels, items, order) = (repository.youtubeFeeds, repository.channels, repository.items, repository.itemOrder)
        let listed = repository.subscriptionsFeed.map(\.id)
        // "2 hours ago" is still what YouTube says: the dates don't move with the clock.
        clock.now += 61
        #expect(await repository.standalone.refreshFeed(.subscriptions, fresh: 30))
        #expect(youtube.reads(.subscriptions) == 2)
        #expect(repository.youtubeFeeds == feeds)
        #expect(repository.channels == channels)
        #expect(repository.items == items && repository.itemOrder == order)
        #expect(repository.subscriptionsFeed.map(\.id) == listed)
    }

    @Test func newVideosJoinTheirChannelsAndKnownDatesStay() async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube, following: channelA)
        let engine = setup.repository.standalone
        let recent = try #require(engine.state.recentVideos[channelA])
        // Its videos in Subscriptions, newest first; not the Short, the live one or another channel's.
        #expect(recent.map(\.id) == ["streamed001", "members0001", "video000001"])
        #expect(recent.first?.video.isPastStream == true)
        #expect(recent.allSatisfy { $0.channelTitle == "Ay" })
        #expect(setup.repository.channel(channelA)?.recent.map(\.id) == ["streamed001", "members0001", "video000001"])
        #expect(engine.state.recentVideos[channelB] == nil)

        // The channel's own feed then says exactly when, and the original title: those stay.
        let exact = clock.now.addingTimeInterval(-3 * 86_400 + 1234)
        engine.replaceState { state in
            state.recentVideos[channelA] = state.recentVideos[channelA]?.map { video in
                guard video.id == "video000001" else { return video }
                var video = video
                (video.title, video.publishedAt) = ("Original title", exact)
                return video
            }
        }
        clock.now += 120
        #expect(await engine.refreshFeed(.subscriptions, fresh: 30))
        let kept = try #require(engine.state.recentVideos[channelA]?.first { $0.id == "video000001" })
        #expect(kept.title == "Original title" && kept.publishedAt == exact)
        #expect(engine.state.accountFeeds?.subscriptions.first { $0.id == "video000001" }?.publishedAt == exact)
        // Home alone adds nothing to the channels.
        engine.replaceState { $0.recentVideos = [:] }
        #expect(await engine.refreshFeed(.home, fresh: 30))
        #expect(engine.state.recentVideos.isEmpty)
    }

    @Test(arguments: AccountFeed.allCases) func oneFailingLeavesTheOtherAlone(failing: AccountFeed) async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube)
        let engine = setup.repository.standalone
        let other: AccountFeed = failing == .home ? .subscriptions : .home
        let before = try #require(engine.state.accountFeeds)
        youtube.answer(failing, (404, ""))
        setup.youtube.flatErrors[failing.ytDlpURL] = "ERROR: something else broke"
        clock.now += 600
        async let failed = engine.refreshFeed(failing, fresh: 30)
        async let worked = engine.refreshFeed(other, fresh: 30)
        #expect(await (failed, worked) == (false, true))
        let after = try #require(engine.state.accountFeeds)
        #expect(after.loadedAt(failing) == before.loadedAt(failing))
        #expect(after.videos(failing) == before.videos(failing))
        #expect(after.loadedAt(other) == clock.now)
        #expect(engine.state.backoffUntil == nil)
        #expect(engine.accountInfo.state == .signedIn)
    }

    @Test(arguments: [429, 503]) func aSlowDownBacksOffEveryAutomaticRead(status: Int) async throws {
        let youtube = try FeedServer()
        let (setup, clock) = try await signedIn(youtube)
        let engine = setup.repository.standalone
        for feed in AccountFeed.allCases { youtube.answer(feed, (status, "")) }
        clock.now += 600
        // Both at once: one slow-down, one backoff.
        async let home = engine.refreshFeed(.home, fresh: 30)
        async let subscriptions = engine.refreshFeed(.subscriptions, fresh: 30)
        #expect(await (home, subscriptions) == (false, false))
        #expect(engine.state.backoffMinutes == 30)
        #expect(engine.state.backoffUntil == clock.now.addingTimeInterval(30 * 60))
        // yt-dlp isn't tried instead.
        #expect(!setup.youtube.flatURLs.contains { $0 == ":ytsubs" || $0 == ":ytrec" })

        // Nothing by itself until it's over: neither the feeds nor the channels.
        let requests = youtube.server.requests.count
        clock.now += 29 * 60
        #expect(await !engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(await !engine.refreshFeed(.home, fresh: 30))
        await engine.checkIfDue(.tick)
        #expect(youtube.server.requests.count == requests)
        // Slowed down again right after: an hour.
        clock.now += 2 * 60
        #expect(await !engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(engine.state.backoffMinutes == 60)
        // A pull goes ahead, and a clean one ends it.
        for feed in AccountFeed.allCases { youtube.answer(feed, nil) }
        #expect(await setup.repository.pullToRefresh() == .done)
        #expect(engine.state.backoffUntil == nil && engine.state.backoffMinutes == 0)
    }

    @Test func aPullReadsBothHoweverFresh() async throws {
        let youtube = try FeedServer()
        let (setup, _) = try await signedIn(youtube)
        #expect(await setup.repository.pullToRefresh() == .done)
        #expect(youtube.reads(.home) == 2 && youtube.reads(.subscriptions) == 2)
    }

    @Test func aPageThatFailsFallsBackToYtDlpNowAndThen() async throws {
        let youtube = try FeedServer()
        for feed in AccountFeed.allCases { youtube.answer(feed, (404, "")) }
        let setup = try StandaloneRepositoryTests.make(server: youtube.server)
        let engine = setup.repository.standalone
        let clock = Clock()
        engine.now = { clock.now }
        setup.youtube.setFlat(":ytsubs", #"{"entries":[{"id":"feedvideo01","title":"From yt-dlp","channel":"Other","channel_id":"UCother0000000000000000a","duration":300}]}"#)
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(await eventually { engine.state.accountFeeds?.subscriptionsLoadedAt != nil && !engine.isChecking })
        #expect(engine.state.accountFeeds?.subscriptions.first?.id == "feedvideo01")
        #expect(engine.accountInfo.state == .signedIn)
        func runs() -> Int { setup.youtube.flatURLs.filter { $0 == ":ytsubs" }.count }
        #expect(runs() == 1)
        // A minute later the page is tried again, but not yt-dlp; five minutes later, that too.
        clock.now += 60
        #expect(await !engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(youtube.reads(.subscriptions) == 2 && runs() == 1)
        clock.now += 240
        #expect(await engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(runs() == 2)
    }

    @Test func aSignedOutPageLeavesItToYtDlp() async throws {
        let youtube = try FeedServer()
        for feed in AccountFeed.allCases { youtube.answer(feed, (200, AccountFeedPages.html(loggedIn: false))) }
        let (setup, clock) = try await signedIn(youtube)
        let engine = setup.repository.standalone
        // yt-dlp read them, and it says the sign-in works.
        #expect(setup.youtube.flatURLs.contains(":ytsubs"))
        #expect(engine.accountInfo.state == .signedIn)
        // Until it says it doesn't.
        setup.youtube.setRejectCookies(true)
        clock.now += 600
        #expect(await !engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(engine.accountInfo.state == .expired)
        let reads = youtube.reads(.subscriptions)
        #expect(await !engine.refreshFeed(.subscriptions, fresh: 30))
        #expect(youtube.reads(.subscriptions) == reads)
    }

    @Test func demoAndSignedOutDontRead() async throws {
        let server = StubServer { _ in (404, "") }
        let demo = Repository(youtube: FakeYouTube(), demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                              network: FixedNetwork(.offline), webSession: server.session)
        demo.start()
        demo.setActive(true)
        #expect(await demo.standalone.refreshFeed(.home, fresh: 0) == false)
        #expect(await demo.pullToRefresh() == .done)
        demo.setActive(false)
        let signedOut = Repository(youtube: FakeYouTube(), defaults: freshDefaults(), directory: temporaryDirectory(),
                                   network: FixedNetwork(.offline), cookieVault: InMemoryCookieVault(), webSession: server.session)
        #expect(await signedOut.standalone.refreshFeed(.subscriptions, fresh: 0) == false)
        #expect(server.requests.isEmpty)
    }
}

/// A made-up ytInitialData with every kind of entry the parser meets, and a page around it.
enum AccountFeedPages {
    private static let defaultBadge = #"{"thumbnailBadgeViewModel":{"text":"12:34","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_DEFAULT"}}"#

    private static func lockup(_ id: String, _ title: String, _ parts: String, badges: String = defaultBadge,
                               image: String = avatar("https://yt3.ggpht.com/a"), rowBadges: String = "",
                               type: String = "LOCKUP_CONTENT_TYPE_VIDEO") -> String {
        let row = rowBadges.isEmpty ? "" : #""badges":[\#(rowBadges)],"#
        return #"""
        {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"\#(id)","contentType":"\#(type)",
          "contentImage":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://i.ytimg.com/vi/\#(id)/small.jpg","width":360},{"url":"https://i.ytimg.com/vi/\#(id)/hq720.jpg","width":720}]},
            "overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[\#(badges)]}}]}},
          "metadata":{"lockupMetadataViewModel":{"title":{"content":"\#(title)"},"image":\#(image),
            "metadata":{"contentMetadataViewModel":{"metadataRows":[{\#(row)"metadataParts":[\#(parts)]}]}}}}}}}}
        """#
    }

    private static func avatar(_ url: String) -> String {
        #"{"decoratedAvatarViewModel":{"avatar":{"avatarViewModel":{"image":{"sources":[{"url":"\#(url)","width":68},{"url":"\#(url)-big","width":176}]}}}}}"#
    }

    private static func channel(_ name: String, _ id: String) -> String {
        #"{"text":{"content":"\#(name)","commandRuns":[{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"\#(id)"}}}}]}}"#
    }

    private static func age(_ short: String, _ long: String) -> String {
        #"{"text":{"content":"\#(short)"},"accessibilityLabel":"\#(long)"}"#
    }

    static func data() -> String {
        let collabImage = #"""
        {"avatarStackViewModel":{"avatars":[{"avatarViewModel":{"image":{"sources":[{"url":"https://yt3.ggpht.com/b","width":68}]}}}],
          "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"showDialogCommand":{"panelLoadingStrategy":{"inlineContent":{"dialogViewModel":{"customContent":{"listViewModel":{"listItems":[
            {"listItemViewModel":{"title":{"content":"Bee"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"\#(channelB)"}}}}}}},
            {"listItemViewModel":{"title":{"content":"Ay"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"\#(channelA)"}}}}}}}
          ]}}}}}}}}}}}}
        """#
        let items = [
            lockup("video000001", "First video", "\(channel("Ay", channelA)),{\"text\":{\"content\":\"11K\"},\"accessibilityLabel\":\"11 thousand views\"},\(age("3d ago", "3 days ago"))"),
            #"{"adSlotRenderer":{"fulfillmentContent":{"fulfilledLayout":{"lockupViewModel":{"contentId":"adverts0001","contentType":"LOCKUP_CONTENT_TYPE_VIDEO","metadata":{"lockupMetadataViewModel":{"title":{"content":"An ad"}}}}}}}}"#,
            lockup("members0001", "For members", "\(channel("Ay", channelA)),\(age("1d ago", "1 day ago"))",
                   rowBadges: #"{"badgeViewModel":{"badgeText":"Members only","badgeStyle":"BADGE_MEMBERS_ONLY"}}"#),
            lockup("livenow0001", "Live now", "\(channel("Ay", channelA)),{\"text\":{\"content\":\"669 watching\"}}",
                   badges: #"{"thumbnailBadgeViewModel":{"text":"LIVE","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE"}}"#),
            lockup("ashort00001", "A Short", "\(channel("Ay", channelA)),\(age("1d ago", "1 day ago"))",
                   badges: #"{"thumbnailBadgeViewModel":{"text":"0:45","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_DEFAULT"}}"#),
            lockup("PLaplaylist", "A playlist", channel("Ay", channelA), type: "LOCKUP_CONTENT_TYPE_PLAYLIST"),
            lockup("collab00001", "Together", "{\"text\":{\"content\":\"Bee\"}},{\"text\":{\"content\":\"and Ay\"}},\(age("1d ago", "1 day ago"))", image: collabImage),
            lockup("streamed001", "Was live", "\(channel("Ay", channelA)),\(age("Streamed 2h ago", "Streamed 2 hours ago"))"),
            lockup("video000001", "First video again", "\(channel("Ay", channelA)),\(age("3d ago", "3 days ago"))"),
            #"{"richItemRenderer":{"content":{"shortsLockupViewModel":{"entityId":"shorts-shelf-item-ashort00002"}}}}"#,
            #"""
            {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"oldstyle001","title":{"runs":[{"text":"Old style"}]},
              "ownerText":{"runs":[{"text":"Bee","navigationEndpoint":{"browseEndpoint":{"browseId":"\#(channelB)"}}}]},
              "publishedTimeText":{"simpleText":"1 month ago"},"viewCountText":{"simpleText":"1,234 views"},"lengthText":{"simpleText":"1:02:03"},
              "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/oldstyle001/hqdefault.jpg","width":480}]}}}}}
            """#,
        ]
        let json = #"{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":["#
            + items.joined(separator: ",") + "]}}}}]}}}"
        return json.replacingOccurrences(of: "\n", with: " ")
    }

    static func html(loggedIn: Bool = true) -> String {
        #"<html><script>ytcfg.set({"LOGGED_IN":\#(loggedIn),"INNERTUBE_CLIENT_VERSION":"2.20261201"});</script><script>var ytInitialData = \#(data());</script></html>"#
    }
}
