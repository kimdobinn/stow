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

    @Test func readsBothPagesWithTheCookies() async throws {
        let server = StubServer { request in
            [AccountFeedReader.homeURL.path, AccountFeedReader.subscriptionsURL.path].contains(request.path)
                ? (200, AccountFeedPages.html()) : (404, "")
        }
        let feeds = try await AccountFeedReader(web: YouTubeWeb(session: server.session)).read(cookies: try fixture("fake-cookies.txt"), now: now)
        #expect(feeds.recommended.count == 5)
        #expect(feeds.subscriptions.count == 5)
        #expect(Set(server.requests.map(\.url)) == [AccountFeedReader.homeURL, AccountFeedReader.subscriptionsURL])
        #expect(server.requests.allSatisfy { $0.headers["Cookie"]?.contains("LOGIN_INFO=") == true })
    }

    @Test func signedOutAndSlowDownAreTold() async throws {
        let cookies = try fixture("fake-cookies.txt")
        let signedOut = StubServer { _ in (200, AccountFeedPages.html(loggedIn: false)) }
        await #expect(throws: StandaloneError.auth) {
            _ = try await AccountFeedReader(web: YouTubeWeb(session: signedOut.session)).read(cookies: cookies, now: now)
        }
        let slow = StubServer { request in request.path == "/" ? (429, "") : (200, AccountFeedPages.html()) }
        await #expect(throws: StandaloneError.rateLimited) {
            _ = try await AccountFeedReader(web: YouTubeWeb(session: slow.session)).read(cookies: cookies, now: now)
        }
        let broken = StubServer { _ in (200, "<html>nothing here</html>") }
        await #expect(throws: StandaloneError.self) {
            _ = try await AccountFeedReader(web: YouTubeWeb(session: broken.session)).read(cookies: cookies, now: now)
        }
    }

    @Test func aFreshPageKeepsTheOlderEntriesBelowIt() {
        func v(_ id: String) -> Video {
            Video(id: id, channelId: channelA, channelTitle: "Ay", title: id, publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
        }
        let merged = AccountFeedMerge.merge([v("new"), v("b")], [v("b"), v("c"), v("d")], limit: 3)
        #expect(merged.map(\.id) == ["new", "b", "c"])
    }
}

/// The engine and the Repository reading the pages: standalone with the phone's sign-in, Mac mode
/// with the Mac's.
@MainActor
@Suite struct AccountFeedReadingTests {
    static func pages(_ request: StubServer.Request) -> (Int, String)? {
        [AccountFeedReader.homeURL.path, AccountFeedReader.subscriptionsURL.path].contains(request.path) ? (200, AccountFeedPages.html()) : nil
    }

    @Test func youtubesPagesAreReadDirectlyAndAgainEveryFewMinutes() async throws {
        let server = try StandaloneRepositoryTests.youtubeServer(extra: Self.pages)
        let setup = try StandaloneRepositoryTests.make(server: server)
        let repository = setup.repository
        repository.chooseStandalone()
        let engine = try #require(repository.standalone)
        var now = Date(timeIntervalSince1970: 1_800_000_000)
        engine.now = { now }
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(await eventually { engine.state.lastCheck != nil && engine.state.accountFeeds != nil && !engine.isChecking })
        #expect(repository.youtubeFeeds.subscriptions.contains { $0.id == "video000001" })
        // yt-dlp didn't read the feeds.
        #expect(!setup.youtube.flatURLs.contains(":ytsubs"))
        #expect(engine.state.channelAvatars[channelA] == "https://yt3.ggpht.com/a-big")
        func reads() -> Int { server.requests.filter { $0.url == AccountFeedReader.subscriptionsURL }.count }
        let before = reads()
        // Just read: not again yet.
        #expect(await repository.readFeedsHere())
        #expect(reads() == before)
        now += 5 * 60
        #expect(await repository.readFeedsHere())
        #expect(reads() == before + 1)
        #expect(engine.state.accountFeeds?.loadedAt == now)
        #expect(server.firebaseRequests.isEmpty)
    }

    @Test func aPageThatFailsFallsBackToYtDlp() async throws {
        // Neither page answers (404).
        let setup = try StandaloneRepositoryTests.make()
        let repository = setup.repository
        repository.chooseStandalone()
        let engine = try #require(repository.standalone)
        setup.youtube.setFlat(":ytsubs", #"{"entries":[{"id":"feedvideo01","title":"From yt-dlp","channel":"Other","channel_id":"UCother0000000000000000a","duration":300}]}"#)
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(await eventually { engine.state.accountFeeds != nil })
        #expect(setup.youtube.flatURLs.contains(":ytsubs"))
        #expect(engine.state.accountFeeds?.subscriptions.first?.id == "feedvideo01")
        #expect(engine.accountInfo.state == .signedIn)
    }

    @Test func aSignedOutPageLeavesItToYtDlp() async throws {
        let server = try StandaloneRepositoryTests.youtubeServer { request in
            Self.pages(request) != nil ? (200, AccountFeedPages.html(loggedIn: false)) : nil
        }
        let setup = try StandaloneRepositoryTests.make(server: server)
        setup.repository.chooseStandalone()
        let engine = try #require(setup.repository.standalone)
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(await eventually { engine.state.accountFeeds != nil })
        // yt-dlp read them, and it says the sign-in works.
        #expect(setup.youtube.flatURLs.contains(":ytsubs"))
        #expect(engine.accountInfo.state == .signedIn)
    }

    // Mac mode

    private let key = Data((0..<32).map { UInt8($0 * 3) })

    private func document(_ name: String, sealing text: String) throws -> String {
        let sealed = try SealHelper.seal(Data(text.utf8), key: key).base64EncodedString()
        return #"{"name":"projects/stow-test/databases/(default)/documents/\#(name)","fields":{"sealed":{"stringValue":"\#(sealed)"}}}"#
    }

    private static func macFeeds(_ ids: [String]) -> String {
        let videos = ids.map { #"{"id":"\#($0)","channelId":"\#(channelB)","channelTitle":"Bee","title":"Mac \#($0)","duration":300}"# }
        return #"{"recommended":[],"subscriptions":[\#(videos.joined(separator: ","))]}"#
    }

    @Test func macModeReadsThePagesWithTheMacsSignIn() async throws {
        let cookies = try document("secrets/cookies", sealing: try fixture("fake-cookies.txt"))
        let feeds = Flag()
        let firstFeeds = try document("secrets/feeds", sealing: Self.macFeeds(["macvideo001"]))
        let laterFeeds = try document("secrets/feeds", sealing: Self.macFeeds(["macvideo002", "video000001"]))
        let server = StubServer { request in
            if let page = Self.pages(request) { return page }
            switch request.path {
            case "\(documentsPrefix)/videos": return (200, #"{"documents":[]}"#)
            case "\(documentsPrefix)/channels": return (200, #"{"documents":[]}"#)
            case "\(documentsPrefix)/shared/phone": return (200, try! fixture("shared-phone.json"))
            case "\(documentsPrefix)/secrets/feeds": return (200, feeds.value ? laterFeeds : firstFeeds)
            case "\(documentsPrefix)/secrets/cookies": return (200, cookies)
            case "\(documentsPrefix):commit": return (200, #"{"writeResults":[{}]}"#)
            case "\(documentsPrefix):runQuery": return (200, #"[{"readTime":"2026-11-27T09:00:01Z"}]"#)
            default: return (404, #"{"error":{"code":404,"status":"NOT_FOUND"}}"#)
            }
        }
        let defaults = freshDefaults()
        defaults.set("stow-test", forKey: "pairedProject")
        defaults.set(key.base64URLEncodedString, forKey: "pairingKey")
        let repository = Repository(config: testConfig, youtube: FakeYouTube(), defaults: defaults, directory: temporaryDirectory(),
                                    tokenStore: InMemoryTokenStore(validTokens()), network: FixedNetwork(.offline),
                                    session: server.session, webSession: server.session)
        #expect(await repository.refresh())
        #expect(repository.youtubeFeeds.subscriptions.map(\.id) == ["macvideo001"])

        // The phone's own read goes on top; the members-only video the Mac doesn't list stays out.
        #expect(await repository.readFeedsHere())
        #expect(repository.youtubeFeeds.subscriptions.map(\.id) == ["video000001", "collab00001", "streamed001", "oldstyle001", "macvideo001"])
        #expect(repository.youtubeFeeds.channelAvatars[channelA] == "https://yt3.ggpht.com/a-big")
        #expect(repository.item("video000001") != nil)
        func reads() -> Int { server.requests.filter { $0.url == AccountFeedReader.subscriptionsURL }.count }
        func cookieReads() -> Int { server.requests.filter { $0.path.hasSuffix("/secrets/cookies") }.count }
        #expect(reads() == 1)
        // Within a minute: not again.
        #expect(await repository.readFeedsHere())
        #expect(reads() == 1)

        // The Mac's newer copy goes on top.
        feeds.value = true
        #expect(await repository.refresh(full: true))
        #expect(repository.youtubeFeeds.subscriptions.map(\.id) == ["macvideo002", "video000001", "collab00001", "streamed001", "oldstyle001"])

        // Pull to refresh doesn't wait for the Mac (which never answers here) once the phone's read worked.
        let clock = ContinuousClock()
        let started = clock.now
        #expect(await repository.pullToRefresh() == .done)
        #expect(clock.now - started < .seconds(10))
        #expect(reads() == 2)
        // The Mac's cookies were read once, and kept.
        #expect(cookieReads() == 1)
        #expect(await eventually { server.requests.contains { $0.path.hasSuffix(":commit") } })

        repository.unpair()
        #expect(repository.youtubeFeeds.isEmpty)
        #expect(await repository.readFeedsHere() == false)
    }

    @Test func membersOnlyVideosTheMacListsStay() async throws {
        let cookies = try document("secrets/cookies", sealing: try fixture("fake-cookies.txt"))
        let macFeeds = try document("secrets/feeds", sealing: Self.macFeeds(["members0001"]))
        let server = StubServer { request in
            if let page = Self.pages(request) { return page }
            switch request.path {
            case "\(documentsPrefix)/videos", "\(documentsPrefix)/channels": return (200, #"{"documents":[]}"#)
            case "\(documentsPrefix)/secrets/feeds": return (200, macFeeds)
            case "\(documentsPrefix)/secrets/cookies": return (200, cookies)
            default: return (404, #"{"error":{"code":404,"status":"NOT_FOUND"}}"#)
            }
        }
        let defaults = freshDefaults()
        defaults.set("stow-test", forKey: "pairedProject")
        defaults.set(key.base64URLEncodedString, forKey: "pairingKey")
        let repository = Repository(config: testConfig, youtube: FakeYouTube(), defaults: defaults, directory: temporaryDirectory(),
                                    tokenStore: InMemoryTokenStore(validTokens()), network: FixedNetwork(.offline),
                                    session: server.session, webSession: server.session)
        _ = await repository.refresh()
        #expect(await repository.readFeedsHere())
        #expect(repository.youtubeFeeds.subscriptions.map(\.id).prefix(2) == ["video000001", "members0001"])
    }

    @Test func demoAndUnpairedDontRead() async throws {
        let server = StubServer { _ in (404, "") }
        let demo = Repository(config: testConfig, youtube: FakeYouTube(), demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                              tokenStore: InMemoryTokenStore(), network: FixedNetwork(.offline), session: server.session, webSession: server.session)
        #expect(await demo.readFeedsHere() == false)
        let unpaired = Repository(config: testConfig, youtube: FakeYouTube(), defaults: freshDefaults(), directory: temporaryDirectory(),
                                  tokenStore: InMemoryTokenStore(), network: FixedNetwork(.offline), session: server.session, webSession: server.session)
        unpaired.chooseMac()
        #expect(await unpaired.readFeedsHere() == false)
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
              "publishedTimeText":{"simpleText":"1 month ago"},"lengthText":{"simpleText":"1:02:03"},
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
