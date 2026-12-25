import Foundation
import Testing
@testable import Stow

struct AccountFeedScheduleTests {
    let start = Date(timeIntervalSince1970: 1_800_000_000)

    @Test func backsOffLongerEachTimeUntilThePageAnswers() {
        var schedule = AccountFeedSchedule()
        #expect(!schedule.isBackingOff(start))
        var waits: [TimeInterval] = []
        for _ in 0..<5 {
            schedule.slowedDown(start)
            waits.append(schedule.backoff)
        }
        #expect(waits == [1800, 3600, 7200, 14_400, 14_400])
        #expect(schedule.isBackingOff(start + 14_399) && !schedule.isBackingOff(start + 14_400))
        // yt-dlp working says nothing about the page.
        schedule.loaded(start, page: false)
        #expect(schedule.isBackingOff(start))
        schedule.loaded(start, page: true)
        #expect(!schedule.isBackingOff(start) && schedule.backoff == 0)
    }

    @Test func subscriptionsEveryMinuteHomeEveryFiveYtDlpEveryTwenty() {
        var schedule = AccountFeedSchedule()
        schedule.loaded(start, page: true)
        #expect(schedule.isFresh(.subscriptions, start + 59) && !schedule.isFresh(.subscriptions, start + 60))
        #expect(schedule.isFresh(.home, start + 299) && !schedule.isFresh(.home, start + 300))
        #expect(schedule.isFallbackDue(start))
        schedule.startedFallback(start)
        #expect(!schedule.isFallbackDue(start + 1199) && schedule.isFallbackDue(start + 1200))
    }

    private func entry(_ id: String, at timestamp: Double? = nil, thumbnail: String = "a.jpg") -> FeedVideo {
        FeedVideo(id: id, channelId: "UC", channelTitle: "C", title: id, duration: nil,
                  thumbnailURL: URL(string: "https://i.ytimg.com/\(thumbnail)"), isMembersOnly: false, isLive: false, timestamp: timestamp)
    }

    @Test func aPageGoesOnTopOfTheOneBefore() {
        let older = ["b", "gone", "c", "d", "e"].map { entry($0) }
        let fresh = ["new", "b", "c"].map { entry($0) }
        // Subscriptions is in time order: "gone" was taken down. Home isn't in any order.
        #expect(AccountFeedMerge.merge(fresh, over: older, .subscriptions).map(\.id) == ["new", "b", "c", "d", "e"])
        #expect(AccountFeedMerge.merge(fresh, over: older, .home).map(\.id) == ["new", "b", "c", "gone", "d", "e"])
        #expect(AccountFeedMerge.merge([entry("x")], over: older, .subscriptions).count == 6)
        let many = (0..<200).map { entry("\($0)") }
        #expect(AccountFeedMerge.merge([entry("x")], over: many, .home).count == AccountFeedMerge.limit)
    }

    @Test func readingTheSamePageAgainChangesNothing() {
        let first = [entry("a", at: 1000, thumbnail: "a.jpg?sig=1")]
        #expect(AccountFeedMerge.merge([entry("a", at: 1060, thumbnail: "a.jpg?sig=2")], over: first, .home) == first)
        // An earlier date is a closer one; a new picture shows.
        let changed = AccountFeedMerge.merge([entry("a", at: 900, thumbnail: "b.jpg")], over: first, .home)
        #expect(changed[0].timestamp == 900 && changed[0].thumbnailURL?.lastPathComponent == "b.jpg")
    }
}

struct NewOnSubscriptionsTests {
    let now = Date(timeIntervalSince1970: 1_800_000_000)

    private func new(_ listed: [Video], seen: [String]?, checked: Set<FeedKind> = [.uploads, .streams], newestKnown: Date? = nil) -> [String] {
        VideoDiffer.newOnSubscriptions(listed, seen: seen, checkedFeeds: checked, newestKnown: newestKnown, now: now).map(\.id)
    }

    @Test func onlyWhatIsAboveTheNewestSeenOneIsNew() {
        let listed = [video("n2", minutesAgo: 1), video("n1", minutesAgo: 5), video("s1", minutesAgo: 60),
                      video("missed", minutesAgo: 90), video("s2", minutesAgo: 120)]
        #expect(new(listed, seen: ["s1", "s2"]) == ["n2", "n1"])
        #expect(new(listed, seen: ["n2", "s1"]).isEmpty)
    }

    @Test func aChannelOrFeedNeverCheckedIsLeftToItsCheck() {
        let listed = [video("n", minutesAgo: 1), video("s", minutesAgo: 60)]
        #expect(new(listed, seen: nil).isEmpty)
        #expect(new(listed, seen: ["s"], checked: [.streams]).isEmpty)
        #expect(new([video("m", minutesAgo: 1, members: true)] + listed, seen: ["s"]) == ["n"])
        #expect(new([video("w", minutesAgo: 1, live: .wasLive)] + listed, seen: ["s"], checked: [.uploads]) == ["n"])
    }

    @Test func withNoneSeenOnThePageDatesDecide() {
        // "2 hours ago" may be anything under 3 hours.
        let listed = [video("n", minutesAgo: 5), video("maybe", minutesAgo: 120), video("old", minutesAgo: 3 * 1440)]
        #expect(new(listed, seen: ["x"], newestKnown: now - 150 * 60) == ["n"])
        #expect(new(listed, seen: ["x"], newestKnown: now - 200 * 60) == ["n", "maybe"])
        // Nothing known of the channel: the last day only. Undated ones are never certain.
        #expect(new(listed + [video("undated")], seen: []) == ["n", "maybe"])
    }

    @Test func liveAndUpcomingAreNotNew() {
        #expect(new([video("l", minutesAgo: 1, live: .live), video("u", minutesAgo: 1, live: .upcoming), video("s", minutesAgo: 9)], seen: ["s"]).isEmpty)
    }
}

/// AppModel reading YouTube's Home and Subscriptions.
@MainActor
struct AccountFeedTests {
    let youtube = FakeYouTube()
    let account = FakeAccount()
    let notifier = FakeNotifier()
    let store = Store(directory: temporaryDirectory())
    let channelId = "UCfollowed"
    let clock = Clock()

    @MainActor final class Clock { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    /// Signed in, with one channel whose feed has v1…v4 (v1 newest).
    private func makeModel(addChannel: Bool = true) async throws -> AppModel {
        account.state = .signedIn
        youtube.channels.withLock { $0[channelId] = ChannelInfo(id: channelId, title: "Followed", handle: nil, avatarURL: nil) }
        youtube.publicFeeds.withLock { $0[channelId] = (1...4).map { video("v\($0)", channel: channelId, minutesAgo: Double($0 * 60)) } }
        try FileManager.default.createDirectory(at: store.directory, withIntermediateDirectories: true)
        try Data("# cookies".utf8).write(to: cookiesFile)
        let model = load()
        await model.check(.launch)
        if addChannel { try await model.addChannel(input: channelId) }
        notifier.newVideoBatches = []
        return model
    }

    private var cookiesFile: URL { store.directory.appending(path: "cookies.txt") }

    private func load() -> AppModel {
        let model = AppModel(youtube: youtube, account: account, store: store, notifier: notifier, cookiesFile: cookiesFile)
        model.feedNow = { [clock] in clock.now }
        model.load()
        return model
    }

    private func entry(_ id: String, channel: String? = nil, minutesAgo: Double? = nil, members: Bool = false) -> FeedVideo {
        FeedVideo(id: id, channelId: channel ?? channelId, channelTitle: "On the page", title: "Video \(id)", duration: 600, thumbnailURL: nil,
                  isMembersOnly: members, isLive: false, timestamp: minutesAgo.map { 1_800_000_000 - $0 * 60 })
    }

    private func page(_ feed: AccountFeedKind, _ videos: [FeedVideo]) { youtube.feedPages.withLock { $0[feed] = .success(videos) } }
    private func page(_ feed: AccountFeedKind, fails error: StowError) { youtube.feedPages.withLock { $0[feed] = .failure(error) } }
    private var listed: [FeedVideo] { (1...4).map { entry("v\($0)", minutesAgo: Double($0 * 60)) } }
    private func reads(_ feed: AccountFeedKind) -> Int { youtube.pageReads.withLock { $0.filter { $0 == feed }.count } }
    private func ytdlpReads(_ feed: AccountFeedKind) -> Int { youtube.ytdlpReads.withLock { $0.filter { $0 == feed }.count } }
    private func pass(_ seconds: TimeInterval) { clock.now += seconds }

    @Test func aNewVideoOnThePageArrivesOnce() async throws {
        let model = try await makeModel()
        #expect(model.inbox.map(\.id) == ["v1", "v2"])
        // The first read: everything is known already.
        page(.subscriptions, listed)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(notifier.newVideoBatches.isEmpty && model.inbox.count == 2)

        page(.subscriptions, [entry("new", minutesAgo: 0.5), entry("other", channel: "UCnotfollowed", minutesAgo: 1)] + listed)
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(notifier.newVideoBatches.map { $0.map(\.id) } == [["new"]])
        #expect(model.inbox.map(\.id) == ["new", "v1", "v2"])
        #expect(model.inbox.first?.video.channelTitle == "Followed")
        #expect(model.log.contains { $0.message.contains("“Video new”") })
        // The alarm can play it.
        #expect(AlarmPlanner.inboxCandidates(settings: .default, channels: model.channels, state: model.currentState).map(\.id).contains("new"))
        #expect(try store.loadState().seenVideoIds[channelId]?.first == "new")

        // Not again: not by the next read, the channel's check, or after a relaunch.
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        youtube.publicFeeds.withLock { $0[channelId]!.insert(video("new", channel: channelId, minutesAgo: 3), at: 0) }
        await model.checkNow()
        #expect(model.lastCheck?.newVideos == 0)
        let relaunched = load()
        await relaunched.check(.launch)
        await relaunched.readAccountFeedIfDue(.subscriptions)
        #expect(relaunched.lastCheck?.newVideos == 0)
        #expect(notifier.newVideoBatches.count == 1)
        #expect(relaunched.inbox.map(\.id) == ["new", "v1", "v2"])
    }

    @Test func theChannelsFeedCorrectsThePagesDate() async throws {
        let model = try await makeModel()
        page(.subscriptions, [entry("new", minutesAgo: 1)] + listed)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.inbox.first?.video.hasApproximateDate == true)

        var exact = video("new", channel: channelId, minutesAgo: 1.7)
        exact.title = "제목"
        youtube.publicFeeds.withLock { [exact] in $0[channelId]!.insert(exact, at: 0) }
        await model.checkNow()
        #expect(model.inbox.first?.video.publishedAt == exact.publishedAt)
        #expect(model.inbox.first?.video.hasApproximateDate == nil && model.inbox.first?.video.title == "제목")
        let stored = model.currentState.recentVideos[channelId]?.first { $0.id == "new" }
        #expect(stored?.publishedAt == exact.publishedAt)
        // What only the page knew stays, and a later read doesn't bring its date back.
        #expect(stored?.duration == 600)
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.subscriptionVideos.first { $0.id == "new" }?.publishedAt == exact.publishedAt)
        #expect(model.inbox.first?.video.publishedAt == exact.publishedAt)
    }

    @Test func aVideoTheCheckFoundFirstIsNotRepeatedByThePage() async throws {
        let model = try await makeModel()
        youtube.publicFeeds.withLock { $0[channelId]!.insert(video("new", channel: channelId, minutesAgo: 1), at: 0) }
        await model.checkNow()
        page(.subscriptions, [entry("new", minutesAgo: 1)] + listed)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(notifier.newVideoBatches.map { $0.map(\.id) } == [["new"]])
        #expect(model.inbox.filter { $0.id == "new" }.count == 1)
    }

    @Test func theFirstReadBringsNoBackCatalogue() async throws {
        // A channel added by hand to settings.json is seeded by the launch check.
        _ = try await makeModel(addChannel: false)
        try store.save(AppSettings(schemaVersion: 1, channels: [Channel(info: ChannelInfo(id: channelId, title: "Followed"))],
                                   checkIntervalMinutes: 30, launchAtLogin: false))
        let edited = load()
        await edited.check(.launch)
        #expect(edited.inbox.map(\.id) == ["v1", "v2"])
        notifier.newVideoBatches = []
        let older = (5...30).map { entry("v\($0)", minutesAgo: Double($0 * 60)) }
        page(.subscriptions, listed + older)
        await edited.readAccountFeedIfDue(.subscriptions)
        #expect(edited.inbox.map(\.id) == ["v1", "v2"])
        #expect(notifier.newVideoBatches.isEmpty)
        // The page itself shows them all.
        #expect(edited.subscriptionVideos.count == 30)
    }

    @Test func anUncheckedChannelIsLeftAlone() async throws {
        let model = try await makeModel(addChannel: false)
        youtube.publicFeeds.withLock { $0[channelId] = nil }
        youtube.streamFeeds.withLock { $0[channelId] = nil }
        try await model.addChannel(input: channelId)   // Uploads couldn't be read.
        page(.subscriptions, listed)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.inbox.isEmpty && notifier.newVideoBatches.isEmpty)
        youtube.publicFeeds.withLock { $0[channelId] = (1...4).map { video("v\($0)", channel: channelId, minutesAgo: Double($0 * 60)) } }
        await model.checkNow()
        #expect(model.inbox.map(\.id) == ["v1", "v2"])
    }

    @Test func membersOnlyVideosWaitForTheirAccessCheck() async throws {
        youtube.lockedVideos.withLock { $0 = ["gold": "Gold"] }
        let model = try await makeModel()
        page(.subscriptions, listed)
        await model.readAccountFeedIfDue(.subscriptions)
        await model.memberAccessChecks?.value
        page(.subscriptions, [entry("mine", minutesAgo: 1, members: true), entry("gold", minutesAgo: 2, members: true)] + listed)
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(notifier.newVideoBatches.isEmpty)
        await model.memberAccessChecks?.value
        #expect(notifier.newVideoBatches.map { $0.map(\.id) } == [["mine"]])
        #expect(model.inbox.map(\.id) == ["mine", "v1", "v2"])
        #expect(!model.subscriptionVideos.contains { $0.id == "gold" })
    }

    @Test func otherChannelsMembersVideosAreLookedUpNowAndThenNotEveryMinute() async throws {
        let model = try await makeModel()
        page(.subscriptions, listed)
        await model.readAccountFeedIfDue(.subscriptions)
        page(.subscriptions, [entry("m1", channel: "UCother", minutesAgo: 1, members: true)] + listed)
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        await model.memberAccessChecks?.value
        #expect(youtube.accessChecks.withLock { $0.isEmpty })
        #expect(!model.subscriptionVideos.contains { $0.id == "m1" })
        pass(15 * 60)
        await model.readAccountFeedIfDue(.subscriptions)
        await model.memberAccessChecks?.value
        #expect(youtube.accessChecks.withLock { $0 } == ["m1"])
        #expect(model.subscriptionVideos.contains { $0.id == "m1" })
    }

    @Test func watchedOnYouTubeAlreadyGoesToRecent() async throws {
        let model = try await makeModel()
        youtube.history.withLock { $0 = .success(["new"]) }
        await model.syncWatched()
        page(.subscriptions, [entry("new", minutesAgo: 1)] + listed)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.isWatched(videoId: "new") && notifier.newVideoBatches.isEmpty)
        #expect(!model.inbox.contains { $0.id == "new" } && model.recentVideos.contains { $0.id == "new" })
    }

    @Test func homeAndSubscriptionsHaveTheirOwnTimesAndTrouble() async throws {
        let model = try await makeModel()
        page(.subscriptions, listed)
        page(.home, fails: .slowDown(429))
        await model.readAccountFeedIfDue(.home)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.homeVideos.isEmpty && !model.subscriptionVideos.isEmpty)
        // YouTube asked to slow down: yt-dlp isn't tried either.
        #expect(ytdlpReads(.home) == 0)

        for _ in 0..<29 {
            pass(60)
            await model.readAccountFeedIfDue(.home)
            await model.readAccountFeedIfDue(.subscriptions)
        }
        #expect(reads(.home) == 1 && reads(.subscriptions) == 30)
        #expect(model.log.filter { $0.message.contains("Home") }.count == 1)
        // After half an hour, and then an hour.
        pass(60)
        await model.readAccountFeedIfDue(.home)
        #expect(reads(.home) == 2)
        pass(59 * 60)
        await model.readAccountFeedIfDue(.home)
        #expect(reads(.home) == 2)
        // Asking by hand still reads, and a page that answers ends it.
        page(.home, [entry("r1", channel: "UCother")])
        await model.refreshAccountFeed(.home)
        #expect(reads(.home) == 3 && model.homeVideos.map(\.id) == ["r1"])
        pass(5 * 60)
        await model.readAccountFeedIfDue(.home)
        #expect(reads(.home) == 4)
        pass(2 * 60)
        await model.readAccountFeedIfDue(.home)
        #expect(reads(.home) == 4)
    }

    @Test func aPageThatCantBeReadGoesThroughYtDlpNowAndThen() async throws {
        let model = try await makeModel()
        page(.subscriptions, fails: .parse("new layout"))
        youtube.ytdlpFeeds.withLock { $0[.subscriptions] = .success([entry("new", minutesAgo: 1)] + listed) }
        for _ in 0..<20 {
            await model.readAccountFeedIfDue(.subscriptions)
            pass(60)
        }
        #expect(ytdlpReads(.subscriptions) == 1)
        #expect(notifier.newVideoBatches.map { $0.map(\.id) } == [["new"]])
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(ytdlpReads(.subscriptions) == 2)
        #expect(model.log.filter { $0.message.contains("Using yt-dlp") }.count == 1)
        page(.subscriptions, listed)
        pass(60)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.log.contains { $0.message == "Reading YouTube's Subscriptions works again." })
    }

    @Test func offlineJustTriesAgain() async throws {
        let model = try await makeModel()
        page(.subscriptions, fails: .network("offline"))
        for _ in 0..<3 {
            await model.readAccountFeedIfDue(.subscriptions)
            pass(60)
        }
        #expect(reads(.subscriptions) == 3 && ytdlpReads(.subscriptions) == 0)
        #expect(model.log.filter { $0.message.contains("offline") }.count == 1)
    }

    @Test func aSignInYtDlpRejectsTooIsExpired() async throws {
        let model = try await makeModel()
        page(.subscriptions, fails: .authExpired)
        youtube.ytdlpFeeds.withLock { $0[.subscriptions] = .failure(.authExpired) }
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(model.signInState == .expired)
        #expect(notifier.problems == ["YouTube sign-in expired"])
        pass(3600)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(reads(.subscriptions) == 1)
    }

    @Test func readsDontOverlap() async throws {
        let model = try await makeModel()
        page(.subscriptions, listed)
        youtube.pageDelay.withLock { $0 = .milliseconds(200) }
        async let first: Void = model.readAccountFeedIfDue(.subscriptions)
        async let second: Void = model.readAccountFeedIfDue(.subscriptions)
        async let asked: Void = model.refreshAccountFeed(.subscriptions)
        _ = await (first, second, asked)
        #expect(reads(.subscriptions) == 1)
        #expect(model.loadingFeeds.isEmpty)
    }

    @Test func signingOutForgetsTheFeeds() async throws {
        let model = try await makeModel()
        page(.subscriptions, [entry("s1", channel: "UCother")])
        youtube.pageDelay.withLock { $0 = .milliseconds(200) }
        let read = Task { await model.readAccountFeedIfDue(.subscriptions) }
        try await Task.sleep(for: .milliseconds(50))
        await model.signOut()
        await read.value
        #expect(model.accountFeeds.isEmpty && model.loadingFeeds.isEmpty)
        await model.readAccountFeedIfDue(.subscriptions)
        #expect(reads(.subscriptions) == 1)
    }

    @Test func homeGetsMoreFromYtDlpOnceAndHidesLockedVideos() async throws {
        youtube.lockedVideos.withLock { $0 = ["r2": "Gold"] }
        let model = try await makeModel()
        page(.home, [entry("r1", channel: "UCother"), entry("r2", channel: "UCother", members: true)])
        youtube.ytdlpFeeds.withLock { $0[.home] = .success((3...120).map { entry("r\($0)", channel: "UCother") }) }
        await model.readAccountFeedIfDue(.home)
        await model.memberAccessChecks?.value
        #expect(model.homeVideos.count == 119)
        #expect(model.homeVideos.prefix(2).map(\.id) == ["r1", "r3"])
        for _ in 0..<5 {
            pass(5 * 60)
            await model.readAccountFeedIfDue(.home)
        }
        #expect(reads(.home) == 6 && ytdlpReads(.home) == 1)
        // Home isn't news.
        #expect(notifier.newVideoBatches.isEmpty)
    }
}

/// Membership levels on the channels' own checks.
@MainActor
struct MemberAccessTests {
    let youtube = FakeYouTube()
    let notifier = FakeNotifier()
    let channelId = "UCmembers"

    private func makeModel() async throws -> AppModel {
        let store = Store(directory: temporaryDirectory())
        let account = FakeAccount()
        account.state = .signedIn
        youtube.channels.withLock { $0[channelId] = ChannelInfo(id: channelId, title: "M", handle: nil, avatarURL: nil) }
        youtube.publicFeeds.withLock { $0[channelId] = [video("v1", channel: channelId, minutesAgo: 1)] }
        let model = AppModel(youtube: youtube, account: account, store: store, notifier: notifier,
                             cookiesFile: store.directory.appending(path: "cookies.txt"))
        model.load()
        await model.check(.launch)
        try await model.addChannel(input: channelId)
        return model
    }

    private func members(_ ids: String...) {
        youtube.membersFeeds.withLock {
            $0[channelId] = .success(MembersFeed(videos: ids.enumerated().map {
                video($1, channel: channelId, minutesAgo: Double($0) * 0.2, members: true)
            }))
        }
    }

    @Test func lockedVideosAreHiddenAndAskedAboutOnce() async throws {
        youtube.lockedVideos.withLock { $0 = ["m2": "Gold"] }
        members("m1", "m2")
        let model = try await makeModel()
        await model.check(.manual)
        await model.memberAccessChecks?.value
        #expect(model.memberAccess(videoId: "m1") == .watchable)
        #expect(model.memberAccess(videoId: "m2") == .locked(level: "Gold"))
        let shown = model.inbox.map(\.id) + model.recentVideos.map(\.id)
        #expect(shown.contains("m1") && !shown.contains("m2"))
        await model.check(.manual)
        await model.memberAccessChecks?.value
        #expect(youtube.accessChecks.withLock { $0.sorted() } == ["m1", "m2"])
    }

    @Test func newMembersVideosAreAnnouncedOnceTheLevelCanWatchThem() async throws {
        youtube.lockedVideos.withLock { $0 = ["m4": "Gold"] }
        members()
        let model = try await makeModel()
        await model.check(.manual)
        await model.memberAccessChecks?.value
        members("m3", "m4")
        notifier.newVideoBatches = []
        await model.check(.manual)
        await model.memberAccessChecks?.value
        #expect(notifier.newVideoBatches.map { $0.map(\.id) } == [["m3"]])
        #expect(model.inbox.map(\.id).contains("m3") && !model.inbox.map(\.id).contains("m4"))
    }

    @Test func aChannelYouArentAMemberOfLosesItsMembersVideosAndFeed() async throws {
        youtube.lockedVideos.withLock { $0 = ["j1": "", "j2": ""] }
        members("j1", "j2")
        let model = try await makeModel()
        await model.check(.manual)
        await model.memberAccessChecks?.value
        let shown = model.inbox.map(\.id) + model.recentVideos.map(\.id)
        #expect(!shown.contains("j1") && !shown.contains("j2"))
        #expect(model.skippedMembersChannels() == [channelId])
        // The members feed isn't fetched again until the weekly look.
        let fetches = youtube.membersFetches.withLock { $0.count }
        await model.check(.manual)
        #expect(youtube.membersFetches.withLock { $0.count } == fetches)
        #expect(model.skippedMembersChannels(now: .now.addingTimeInterval(8 * 86_400)).isEmpty)
    }

    @Test func membersFirstVideosThatWentPublicStay() async throws {
        youtube.publicNow.withLock { $0 = ["p1"] }
        members("p1")
        let model = try await makeModel()
        await model.check(.manual)
        await model.memberAccessChecks?.value
        #expect(model.memberAccess(videoId: "p1") == .nowPublic)
        #expect((model.inbox.map(\.id) + model.recentVideos.map(\.id)).contains("p1"))
        #expect(model.skippedMembersChannels().isEmpty)
    }

    @Test func pastStreamsAreNotNewsAtFirst() async throws {
        var stream = video("s1", channel: channelId, minutesAgo: 0.5, live: .wasLive)
        stream.duration = 7200
        youtube.streamFeeds.withLock { [stream] in $0[channelId] = [stream] }
        let model = try await makeModel()
        #expect(!model.inbox.contains { $0.id == "s1" })
        #expect(model.recentVideos.first { $0.id == "s1" }?.duration == 7200)
    }
}
