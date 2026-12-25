import Foundation
import Testing
@testable import StowKit

/// The Repository end to end: a fake yt-dlp and a stubbed youtube.com, with Firebase's hosts on
/// the same stub as a tripwire (none may ever be asked).
@MainActor
@Suite struct StandaloneRepositoryTests {
    static let channelId = "UCtestchannel00000000001"
    static let streamsURL = "https://www.youtube.com/channel/\(channelId)/streams"
    static let streamsJSON = #"""
    {"channel":"Test Channel","entries":[
      {"id":"str00000001","title":"Launch replay","live_status":"was_live","duration":5400,"timestamp":1795000000},
      {"id":"str00000002","title":"Live now","live_status":"is_live"}
    ]}
    """#

    /// youtube.com answers from the fixtures; anything else is a 404.
    static func youtubeServer(extra: ((StubServer.Request) -> (Int, String)?)? = nil) throws -> StubServer {
        let rss = try fixture("rss-uploads.xml")
        let page = try fixture("channel-page.html")
        return StubServer { request in
            if let answer = extra?(request) { return answer }
            if firebaseHosts.contains(request.url.host() ?? "") { return (500, "{}") }
            switch request.path {
            case "/feeds/videos.xml":
                if request.query["playlist_id"] == ["UULFtestchannel00000000001"] { return (200, rss) }
                return (404, "")
            case "/@TestChannel", "/channel/\(channelId)": return (200, page)
            case "/watch": return (200, #"{"videoDetails":{"channelId":"\#(channelId)"}}"#)
            default: return (404, "")
            }
        }
    }

    struct Setup {
        let repository: Repository
        let youtube: FakeYouTube
        let server: StubServer
        let vault: InMemoryCookieVault
        let directory: URL
        let defaults: UserDefaults
    }

    static func make(server: StubServer? = nil, defaults: UserDefaults = freshDefaults(), directory: URL = temporaryDirectory(),
                     vault: InMemoryCookieVault = InMemoryCookieVault(),
                     handover: MacHandoverSource? = nil) throws -> Setup {
        let server = try server ?? youtubeServer()
        let youtube = FakeYouTube()
        youtube.flat[streamsURL] = streamsJSON
        let repository = Repository(youtube: youtube, defaults: defaults, directory: directory, network: FixedNetwork(.offline),
                                    cookieVault: vault, webSession: server.session, macHandover: handover)
        return Setup(repository: repository, youtube: youtube, server: server, vault: vault, directory: directory, defaults: defaults)
    }

    @Test func aFreshInstallStartsOnItsOwn() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        // Nothing followed: the check finds nothing, and Home falls back to "everything" (empty).
        #expect(await eventually { repository.standalone.state.lastCheck != nil })
        #expect(repository.everything.isEmpty)
        #expect(!repository.standalone.showsSignInPrompt)
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func followingSeedsTheChannel() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        let added = try await engine.addChannel(input: "@TestChannel")
        #expect(added.id == Self.channelId)
        #expect(added.title == "Test & Channel")
        #expect(added.handle == "@TestChannel")
        #expect(repository.followedIds == [Self.channelId])
        #expect(await eventually { repository.channel(Self.channelId)?.recent.count == 3 })
        let recent = try #require(repository.channel(Self.channelId)?.recent)
        // The channel's own name, uploads and the finished stream (not the live one), newest first.
        #expect(recent.map(\.id) == ["vid00000001", "str00000001", "vid00000002"])
        #expect(recent.allSatisfy { $0.channelTitle == "Test & Channel" })
        #expect(recent[1].isPastStream)
        #expect(!recent.contains { $0.id == "str00000002" })
        #expect(repository.everything.map(\.id).contains("vid00000001"))
        #expect(repository.subscribedChannels.map(\.id) == [Self.channelId])
        #expect(engine.state.fetchedAt[Self.channelId]?.uploads != nil)
        #expect(engine.state.fetchedAt[Self.channelId]?.streams != nil)

        // The same channel by another form, and inputs that aren't channels.
        await #expect(throws: StandaloneError.alreadyAdded("Test & Channel")) {
            _ = try await engine.addChannel(input: "https://www.youtube.com/channel/\(Self.channelId)")
        }
        await #expect(throws: StandaloneError.alreadyAdded("Test & Channel")) {
            _ = try await engine.addChannel(input: "https://www.youtube.com/watch?v=vid00000001")
        }
        await #expect(throws: StandaloneError.notFound("@thishandledoesnotexist12345")) {
            _ = try await engine.addChannel(input: "@thishandledoesnotexist12345")
        }
        await #expect(throws: StandaloneError.invalidInput("not a channel!!")) {
            _ = try await engine.addChannel(input: "not a channel!!")
        }
        // Kept across launches.
        let again = try Self.make(server: setup.server, defaults: setup.defaults, directory: setup.directory, vault: setup.vault)
        #expect(again.repository.channel(Self.channelId)?.recent.count == 3)
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func pullRefreshesAndASecondPullReusesTheAnswer() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@TestChannel", avatarURL: "https://a"))
        // The launch check, then the new channel's seed (both read its Live tab).
        #expect(await eventually { setup.youtube.flatURLs.filter { $0 == Self.streamsURL }.count == 2 && !engine.isChecking })
        #expect(engine.state.lastCheck?.trigger == "launch")
        #expect(await repository.pullToRefresh() == .done)
        let requests = setup.server.requests.count
        #expect(await repository.pullToRefresh() == .done)
        #expect(setup.server.requests.count == requests)
        // Automatic checks wait 15 minutes.
        await engine.checkIfDue(.foreground)
        #expect(setup.server.requests.count == requests)
        engine.now = { .now.addingTimeInterval(16 * 60) }
        await engine.checkIfDue(.tick)
        #expect(setup.server.requests.count > requests)
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func seedingAChannelLeavesTheScheduleAlone() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        #expect(await eventually { engine.state.lastCheck != nil && !engine.isChecking })
        // A full check an hour ago that failed twice in a row and backed off.
        let hourAgo = Date.now.addingTimeInterval(-3600)
        let record = CheckRecord(trigger: "tick", startedAt: hourAgo, finishedAt: hourAgo, channelsChecked: 5, errors: ["X: uploads failed"])
        let backoffUntil = Date.now.addingTimeInterval(20 * 60)
        engine.replaceState {
            $0.lastCheck = record
            $0.failedCheckStreak = 2
            $0.backoffMinutes = 60
            $0.backoffUntil = backoffUntil
        }
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await eventually { repository.channel(Self.channelId)?.recent.count == 3 && !engine.isChecking })
        // Fetched cleanly, but the check schedule, the streak and the backoff are the full check's.
        #expect(engine.state.fetchedAt[Self.channelId]?.uploads != nil)
        #expect(engine.state.lastCheck == record)
        #expect(engine.state.failedCheckStreak == 2)
        #expect(engine.state.backoffMinutes == 60)
        #expect(engine.state.backoffUntil == backoffUntil)
        #expect(engine.checkStatus.lastCheck?.channelsChecked == 5)
        // The footer says when the channels were last read: the seed, not the hour-old check.
        let readAt = try #require(engine.checkStatus.lastReadAt)
        #expect(readAt > hourAgo.addingTimeInterval(30 * 60))
        // The next full check (a pull) is clean: that one resets them.
        #expect(await repository.pullToRefresh() == .done)
        #expect(engine.state.lastCheck?.trigger == "pull")
        #expect(engine.state.failedCheckStreak == 0)
        #expect(engine.state.backoffUntil == nil && engine.state.backoffMinutes == 0)
    }

    @Test func tooManyRequestsBacksOff() async throws {
        let server = try Self.youtubeServer { request in request.path == "/feeds/videos.xml" ? (429, "") : nil }
        let setup = try Self.make(server: server)
        setup.repository.start()
        let engine = setup.repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await eventually { engine.state.backoffUntil != nil && !engine.isChecking })
        let before = engine.state.backoffMinutes
        #expect([30, 60].contains(before))
        // Automatic checks wait; pull doesn't, and doubles it.
        let requests = server.requests.count
        await engine.checkIfDue(.foreground)
        #expect(server.requests.count == requests)
        let pull = await setup.repository.pullToRefresh()
        #expect(pull == .slowedDown)
        #expect(engine.state.backoffMinutes == before * 2)
    }

    @Test func aCheckThatCouldntReachYouTubeDoesntCount() async throws {
        let offline = Flag()
        offline.value = true
        let server = try Self.youtubeServer { request in
            offline.value && request.path == "/feeds/videos.xml" ? (StubServer.offline, "") : nil
        }
        let setup = try Self.make(server: server)
        // yt-dlp can't reach YouTube either.
        setup.youtube.flatErrors[Self.streamsURL] = "ERROR: [youtube:tab] Unable to download webpage: <urlopen error [Errno 8] nodename nor servname provided, or not known>"
        setup.repository.start()
        let engine = setup.repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await engine.refresh() == .youtubeFailed)
        let record = try #require(engine.state.lastCheck)
        #expect(record.offline)
        #expect(record.trigger == "pull")
        #expect(engine.state.backoffUntil == nil)
        #expect(engine.checkStatus.couldntReachYouTube)
        #expect(engine.checkStatus.lastReadAt == nil)
        // Kept in standalone.json.
        #expect(StandaloneStore(directory: setup.directory).load().lastCheck?.offline == true)

        // The next automatic check doesn't wait 15 minutes: it runs, and reaches YouTube this time.
        #expect(await eventually { !engine.isChecking })
        offline.value = false
        setup.youtube.flatErrors = [:]
        await engine.checkIfDue(.tick)
        let online = try #require(engine.state.lastCheck)
        #expect(online.trigger == "tick")
        #expect(!online.offline)
        #expect(!engine.checkStatus.couldntReachYouTube)
        #expect(engine.checkStatus.lastReadAt != nil)
        // Now one does.
        await engine.checkIfDue(.tick)
        #expect(engine.state.lastCheck == online)
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func aLiveTabWithoutStatesIsNotCountedAsRead() async throws {
        let setup = try Self.make()
        // An older yt-dlp: the Live tab's entries without their live_status.
        setup.youtube.setFlat(Self.streamsURL, #"""
            {"channel":"Test Channel","entries":[{"id":"str00000001","title":"Launch replay"},{"id":"str00000002","title":"Live now"}]}
            """#)
        setup.repository.start()
        let engine = setup.repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        _ = await engine.refresh()
        #expect(engine.state.fetchedAt[Self.channelId]?.uploads != nil)
        #expect(engine.state.fetchedAt[Self.channelId]?.streams == nil)
        #expect(engine.state.lastCheck?.errors.contains { $0.contains("yt-dlp gave no stream states") } == true)
        #expect(engine.state.recentVideos[Self.channelId]?.contains { $0.id.hasPrefix("str") } == false)
        // With the states, the next check reads it.
        setup.youtube.setFlat(Self.streamsURL, Self.streamsJSON)
        engine.now = { .now.addingTimeInterval(16 * 60) }
        await engine.checkIfDue(.tick)
        #expect(engine.state.fetchedAt[Self.channelId]?.streams != nil)
        #expect(engine.state.recentVideos[Self.channelId]?.contains { $0.id == "str00000001" } == true)
    }

    @Test func aBrokenUploadsFeedFallsBackToTheVideosTab() async throws {
        let server = try Self.youtubeServer { request in
            request.query["playlist_id"] == ["UULFtestchannel00000000001"] ? (503, "") : nil
        }
        let setup = try Self.make(server: server)
        setup.youtube.setFlat("https://www.youtube.com/channel/\(Self.channelId)/videos", #"""
            {"channel":"Test","channel_id":"\#(Self.channelId)","entries":[
              {"id":"tab00000001","title":"From the tab","duration":600,"timestamp":1796000000},
              {"id":"tab00000002","url":"https://www.youtube.com/shorts/tab00000002","duration":30}]}
            """#)
        setup.repository.start()
        let engine = setup.repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await eventually { setup.repository.item("tab00000001") != nil })
        #expect(setup.repository.item("tab00000002") == nil)
        #expect(await eventually { engine.state.lastCheck != nil && !engine.isChecking })
        #expect(engine.state.backoffUntil == nil)
        // The tab's date is yt-dlp's approximate one: a later check keeps the first one it gave.
        let first = try #require(engine.state.recentVideos[Self.channelId]?.first { $0.id == "tab00000001" }?.publishedAt)
        setup.youtube.setFlat("https://www.youtube.com/channel/\(Self.channelId)/videos", #"""
            {"channel":"Test","channel_id":"\#(Self.channelId)","entries":[
              {"id":"tab00000001","title":"From the tab","duration":600,"timestamp":1796500000}]}
            """#)
        _ = await setup.repository.pullToRefresh()
        #expect(engine.state.recentVideos[Self.channelId]?.first { $0.id == "tab00000001" }?.publishedAt == first)
    }

    @Test func groupsAreLocalAndFollowTheirChannels() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        let group = repository.createGroup("Space")
        let followed = repository.setInGroup(group.id, channel: GroupChannel(id: Self.channelId, title: "Test"), included: true)
        #expect(followed)
        #expect(repository.groups.first?.channels.map(\.id) == [Self.channelId])
        #expect(repository.followedIds == [Self.channelId])
        // Its picture and handle come from its page.
        #expect(await eventually { engine.channels.first?.avatarURL == "https://yt3.googleusercontent.com/fake-avatar=s900" })
        // Already followed: no "following too".
        let second = repository.createGroup("Again")
        #expect(!repository.setInGroup(second.id, channel: GroupChannel(id: Self.channelId, title: "Test"), included: true))
        repository.moveGroup(second.id, by: -1)
        #expect(repository.groups.map(\.name) == ["Again", "Space"])
        // Unfollowing takes it out of every group.
        engine.unfollow(Self.channelId)
        #expect(repository.groups.allSatisfy { $0.channels.isEmpty })
        #expect(repository.channels.isEmpty)
        #expect(engine.state.recentVideos[Self.channelId] == nil)
        // Kept in standalone.json.
        let again = try Self.make(server: setup.server, defaults: setup.defaults, directory: setup.directory)
        #expect(again.repository.groups.map(\.name) == ["Again", "Space"])
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func downloadsAndWatchedStayOnThePhone() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await eventually { repository.item("vid00000001") != nil })
        let item = try #require(repository.item("vid00000001"))
        repository.download(item)
        #expect(repository.local["vid00000001"]?.video?.id == "vid00000001")
        // Unfollowed: the download stays listed.
        engine.unfollow(Self.channelId)
        #expect(repository.item("vid00000001")?.state == .queued)
        #expect(repository.downloadItems.map(\.id) == ["vid00000001"])
        // Watched lives on the phone.
        repository.setWatched("vid00000001", true)
        #expect(repository.prefs.watchedHere.contains("vid00000001"))
        #expect(repository.item("vid00000001")?.watched == true)
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func expiredCookiesShowTheBannerOnceAndSignOutClears() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        var notifications = 0
        repository.onYouTubeSignedOut = { notifications += 1 }
        repository.start()
        let engine = repository.standalone
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        #expect(engine.accountInfo.state == .signedIn)
        #expect(engine.accountInfo.source == .file)
        #expect(setup.vault.load() != nil)
        #expect(!(try String(contentsOf: engine.store.file, encoding: .utf8)).contains("FAKE"))
        setup.youtube.setRejectCookies(true)
        _ = await repository.pullToRefresh()
        #expect(engine.accountInfo.state == .expired)
        #expect(engine.showsExpiredBanner)
        #expect(notifications == 1)
        #expect(engine.cookiesFile() == nil)
        // While expired, no members, feeds or history reads; and it stays expired (one notification).
        let calls = setup.youtube.flatURLs.count
        engine.now = { .now.addingTimeInterval(2 * 60) }
        _ = await repository.pullToRefresh()
        #expect(!setup.youtube.flatURLs.dropFirst(calls).contains { $0.hasPrefix(":") || $0.contains("list=UUM") })
        #expect(notifications == 1)
        engine.closeExpiredBanner()
        #expect(!engine.showsExpiredBanner)
        // A members-only download says why.
        let members = Video(id: "mem00000001", channelId: Self.channelId, channelTitle: "T", title: "M", publishedAt: nil,
                            thumbnailURL: nil, isMembersOnly: true)
        #expect(repository.downloadFailure(members, error: nil) == "YouTube signed you out. Sign in again in Settings.")

        engine.signOut()
        #expect(engine.accountInfo.state == .signedOut)
        #expect(setup.vault.load() == nil)
        #expect(engine.state.accountFeeds == nil && engine.state.youTubeHistory.isEmpty && engine.state.pendingYouTubeWatched.isEmpty)
        #expect(repository.downloadFailure(members, error: nil) == "Members-only. Sign in to YouTube in Settings.")
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func signedInReadsFeedsAndSyncsWatched() async throws {
        let setup = try Self.make()
        let repository = setup.repository
        repository.start()
        let engine = repository.standalone
        engine.follow(ChannelInfo(id: Self.channelId, title: "Test", handle: "@t", avatarURL: "https://a"))
        #expect(await eventually { repository.item("vid00000002") != nil })
        let youtube = setup.youtube
        youtube.setFlat(":ytrec", #"{"entries":[{"id":"rec00000001","title":"Rec","channel":"Other","channel_id":"UCother0000000000000000a","duration":300},{"id":"mem00000009","title":"M","channel":"Other","channel_id":"UCother0000000000000000a","duration":300,"availability":"subscriber_only"}]}"#)
        youtube.setFlat(":ytsubs", #"{"entries":[{"id":"vid00000001","title":"From feed","channel":"Test","channel_id":"\#(Self.channelId)","duration":620}]}"#)
        youtube.setFlat(":ythistory", #"{"entries":[{"id":"vid00000002"},{"id":"unknown0001"}]}"#)
        // A rejected verification isn't stored.
        youtube.setRejectCookies(true)
        await #expect(throws: StandaloneError.rejected) {
            try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .web)
        }
        #expect(setup.vault.load() == nil)
        youtube.setRejectCookies(false)
        try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .web)
        #expect(await eventually { engine.state.lastWatchSync != nil && engine.state.accountFeeds != nil })
        // The members-only one shows once its access is known (the fake's lookup says watchable).
        #expect(engine.state.access("mem00000009") == .watchable)
        #expect(repository.recommended.map(\.id) == ["rec00000001", "mem00000009"])
        // A feed video without a date takes the channel's known date.
        #expect(repository.youtubeFeeds.subscriptions.first?.publishedAt != nil)
        // Watched on YouTube: watched here, for videos the phone knows.
        #expect(repository.item("vid00000002")?.watched == true)
        #expect(!repository.prefs.watchedHere.contains("unknown0001"))
        // Marked here: sent to YouTube.
        repository.setWatched("vid00000001", true)
        #expect(await eventually { youtube.marked == ["vid00000001"] })
        #expect(await eventually { engine.state.pendingYouTubeWatched.isEmpty })
        #expect(youtube.flatCalls.contains { $0.url.contains("list=UUMF") && $0.cookies })
        #expect(setup.server.firebaseRequests.isEmpty)
    }

    @Test func aSignInLeftByAnEarlierInstallIsDeleted() throws {
        // The Keychain outlives a deleted app; standalone.json doesn't.
        let vault = InMemoryCookieVault(Data(try fixture("fake-cookies.txt").utf8))
        let setup = try Self.make(vault: vault)
        #expect(setup.repository.standalone.accountInfo.state == .signedOut)
        #expect(vault.load() == nil)
    }

    @Test func aSignInTheKeychainRefusesIsNotReportedAsOne() async throws {
        let vault = InMemoryCookieVault()
        let setup = try Self.make(vault: vault)
        setup.repository.start()
        let engine = setup.repository.standalone
        vault.failSaves = true
        await #expect(throws: StandaloneError.self) {
            try await engine.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        }
        #expect(engine.accountInfo.state == .signedOut)
        // A later launch doesn't find a sign-in without cookies.
        vault.failSaves = false
        let again = try Self.make(server: setup.server, defaults: setup.defaults, directory: setup.directory, vault: vault)
        #expect(again.repository.standalone.accountInfo.state == .signedOut)
    }
}

final class Flag: @unchecked Sendable {
    private let lock = NSLock()
    private var stored = false
    var value: Bool {
        get { lock.withLock { stored } }
        set { lock.withLock { stored = newValue } }
    }
}
