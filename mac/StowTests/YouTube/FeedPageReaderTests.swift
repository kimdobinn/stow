import Foundation
import Synchronization
import Testing
@testable import Stow

private let channelA = "UC" + String(repeating: "a", count: 22)
private let channelB = "UC" + String(repeating: "b", count: 22)

/// YouTube's Home and Subscriptions pages, read directly: the page shapes of late 2026, made up.
struct FeedPageReaderTests {
    let now = Date(timeIntervalSince1970: 1_800_000_000)
    let cookiesFile = temporaryDirectory().appending(path: "cookies.txt")

    private func writeCookies() throws {
        try FileManager.default.createDirectory(at: cookiesFile.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data("""
        # Netscape HTTP Cookie File

        .youtube.com\tTRUE\t/\tTRUE\t1900000000\tLOGIN_INFO\tfake-login
        .youtube.com\tTRUE\t/\tTRUE\t0\tYSC\tfake-session
        #HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1900000000\tSID\tfake-sid
        .youtube.com\tTRUE\t/\tTRUE\t1700000000\tOLD\texpired
        .google.com\tTRUE\t/\tTRUE\t1900000000\tNID\tgoogle-only
        """.utf8).write(to: cookiesFile)
    }

    private func reader(status: Int = 200, url: String? = nil, _ html: String) -> FeedPageReader {
        FeedPageReader { requested, _ in
            YouTubeHTTP.Response(data: Data(html.utf8), status: status, url: url.flatMap(URL.init(string:)) ?? requested)
        }
    }

    @Test func readsTodaysLockupsInOrder() throws {
        let videos = try FeedPageParser.parse(Data(FeedPageFixture.data().utf8), now: now)
        #expect(videos.map(\.id) == ["video000001", "members0001", "collab00001", "streamed001", "oldstyle001"])
        #expect(videos[0] == FeedVideo(id: "video000001", channelId: channelA, channelTitle: "Ay", title: "First video", duration: 754,
                                       thumbnailURL: URL(string: "https://i.ytimg.com/vi/video000001/hq720.jpg"),
                                       isMembersOnly: false, isLive: false, timestamp: 1_800_000_000 - 3 * 86_400))
        #expect(videos[1].isMembersOnly)
        // A video by two channels belongs to the first.
        #expect(videos[2].channelId == channelB && videos[2].channelTitle == "Bee")
        #expect(videos[3].wasLive && videos[3].timestamp == 1_800_000_000 - 2 * 3600)
        #expect(videos[4].channelId == channelB && videos[4].duration == 3723 && videos[4].timestamp == 1_800_000_000 - 30 * 86_400)
    }

    @Test func agesAndLengths() {
        #expect(FeedPageParser.ageSeconds("5 minutes ago") == 300)
        #expect(FeedPageParser.ageSeconds("1 day ago") == 86_400)
        #expect(FeedPageParser.ageSeconds("2w ago") == 1_209_600)
        #expect(FeedPageParser.ageSeconds("3mo ago") == 7_776_000)
        #expect(FeedPageParser.ageSeconds("Streamed 4h ago") == 14_400)
        #expect(FeedPageParser.ageSeconds("669 watching") == nil)
        #expect(FeedPageParser.durationSeconds("0:59") == 59)
        #expect(FeedPageParser.durationSeconds("1:02:03") == 3723)
        #expect(FeedPageParser.durationSeconds("LIVE") == nil)
    }

    @Test func asksForThePageWithYouTubesCookiesOnly() async throws {
        try writeCookies()
        let asked = Mutex<[(URL, String)]>([])
        let reader = FeedPageReader { url, cookie in
            asked.withLock { $0.append((url, cookie)) }
            return YouTubeHTTP.Response(data: Data(FeedPageFixture.html().utf8), status: 200, url: url)
        }
        #expect(try await reader.read(.subscriptions, cookiesFile: cookiesFile, now: now).count == 5)
        #expect(try await reader.read(.home, cookiesFile: cookiesFile, now: now).count == 5)
        #expect(asked.withLock { $0.map(\.0.absoluteString) } == ["https://www.youtube.com/feed/subscriptions", "https://www.youtube.com/"])
        #expect(asked.withLock { $0.first?.1 } == "LOGIN_INFO=fake-login; SID=fake-sid; YSC=fake-session; SOCS=CAI")
    }

    @Test func troubleIsToldApart() async throws {
        await #expect(throws: StowError.notSignedIn) { try await reader("").read(.home, cookiesFile: cookiesFile) }
        try writeCookies()
        await #expect(throws: StowError.slowDown(429)) { try await reader(status: 429, "").read(.home, cookiesFile: cookiesFile) }
        await #expect(throws: StowError.slowDown(503)) { try await reader(status: 503, "").read(.home, cookiesFile: cookiesFile) }
        await #expect(throws: StowError.authExpired) {
            try await reader(FeedPageFixture.html(loggedIn: false)).read(.home, cookiesFile: cookiesFile)
        }
        await #expect(throws: StowError.authExpired) {
            try await reader(url: "https://accounts.google.com/ServiceLogin", "").read(.home, cookiesFile: cookiesFile)
        }
        for html in ["<html>nothing here</html>", #"var ytInitialData = {"contents":{"new":"layout"}};"#, #"var ytInitialData = {"cut":"#] {
            do {
                _ = try await reader(html).read(.home, cookiesFile: cookiesFile)
                Issue.record("read \(html)")
            } catch StowError.parse {}
        }
    }

    /// The real page: `TEST_RUNNER_STOW_FEED_COOKIES=<a cookies.txt copy>`.
    @Test(.enabled(if: ProcessInfo.processInfo.environment["STOW_FEED_COOKIES"] != nil))
    func readsTheRealPages() async throws {
        let file = URL(filePath: ProcessInfo.processInfo.environment["STOW_FEED_COOKIES"]!)
        for feed in AccountFeedKind.allCases {
            let started = ContinuousClock.now
            let videos = try await FeedPageReader().read(feed, cookiesFile: file)
            print("\(feed): \(videos.count) videos, \(videos.filter { $0.timestamp != nil }.count) dated,",
                  "\(videos.filter { $0.channelId.isEmpty }.count) without a channel, in \(ContinuousClock.now - started)")
            #expect(videos.count >= 5)
        }
    }
}

/// A made-up ytInitialData with every kind of entry the parser meets, and a page around it.
enum FeedPageFixture {
    private static let defaultBadge = #"{"thumbnailBadgeViewModel":{"text":"12:34","badgeStyle":"THUMBNAIL_OVERLAY_BADGE_STYLE_DEFAULT"}}"#
    private static let avatar = #"{"decoratedAvatarViewModel":{"avatar":{"avatarViewModel":{"image":{"sources":[{"url":"https://yt3.ggpht.com/a","width":68}]}}}}}"#

    private static func lockup(_ id: String, _ title: String, _ parts: String, badges: String = defaultBadge,
                               image: String = avatar, rowBadges: String = "", type: String = "LOCKUP_CONTENT_TYPE_VIDEO") -> String {
        let row = rowBadges.isEmpty ? "" : #""badges":[\#(rowBadges)],"#
        return #"""
        {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"\#(id)","contentType":"\#(type)",
          "contentImage":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://i.ytimg.com/vi/\#(id)/small.jpg","width":360},{"url":"https://i.ytimg.com/vi/\#(id)/hq720.jpg","width":720}]},
            "overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[\#(badges)]}}]}},
          "metadata":{"lockupMetadataViewModel":{"title":{"content":"\#(title)"},"image":\#(image),
            "metadata":{"contentMetadataViewModel":{"metadataRows":[{\#(row)"metadataParts":[\#(parts)]}]}}}}}}}}
        """#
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
            {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"oldstyle001","title":{"runs":[{"text":"Old {style\" }"}]},
              "ownerText":{"runs":[{"text":"Bee","navigationEndpoint":{"browseEndpoint":{"browseId":"\#(channelB)"}}}]},
              "publishedTimeText":{"simpleText":"1 month ago"},"lengthText":{"simpleText":"1:02:03"},
              "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/oldstyle001/hqdefault.jpg","width":480}]}}}}}
            """#,
        ]
        return #"{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":["#
            + items.joined(separator: ",") + "]}}}}]}}}"
    }

    static func html(loggedIn: Bool = true) -> String {
        #"<html><script>ytcfg.set({"LOGGED_IN":\#(loggedIn)});</script><script>var ytInitialData = \#(data());</script></html>"#
    }
}
