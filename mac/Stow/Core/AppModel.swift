import Foundation
import Observation

/// Single source of truth for the UI. All mutations persist immediately.
@MainActor
@Observable
final class AppModel {
    static let maxConcurrentChannels = 3
    static let inboxLimit = 300
    /// Videos kept per channel for the Inbox's "Recent" feed.
    static let recentPerChannel = 30
    static let minimumCheckIntervalMinutes = 5
    /// Checks with errors in a row before notifying, so a brief outage stays quiet.
    static let failureNotifyStreak = 3
    static let alarmPlayedLimit = 500
    static let watchedLimit = 2000
    /// A settings.json this fresh that doesn't decode may be half-written; it's read again later.
    static let settingsSettleTime: TimeInterval = 2

    /// In settings.json order.
    var channels: [Channel] { settings.channels }
    /// Newest first. Members-only videos show only once the account is known to be able to watch them.
    var inbox: [InboxItem] { state.inbox.filter { !isHidden($0.video) } }
    /// Every channel's recent videos that aren't in the Inbox, newest first.
    var recentVideos: [Video] {
        channels.flatMap { recentVideos(channelId: $0.id) }
            .sorted { ($0.publishedAt ?? .distantPast) > ($1.publishedAt ?? .distantPast) }
    }

    /// One channel's recent videos that aren't in the Inbox, newest first. Dismissing an Inbox
    /// video moves it here.
    func recentVideos(channelId: String) -> [Video] {
        let inboxIds = Set(state.inbox.map(\.id))
        return (state.recentVideos[channelId] ?? [])
            .filter { !inboxIds.contains($0.id) && !isHidden($0) }
            .sorted { ($0.publishedAt ?? .distantPast) > ($1.publishedAt ?? .distantPast) }
    }
    var lastCheck: CheckResult? { state.lastCheck }
    private(set) var signInState: SignInState = .unknown
    private(set) var isChecking = false
    /// Newest first, capped.
    private(set) var log: [LogEntry] = []
    private(set) var launchAtLogin = false
    private(set) var isSyncingWatched = false
    /// Why the last watch-history sync failed; nil once one succeeds.
    private(set) var watchSyncError: String?
    /// `state.watchedIds` as a set, for the Inbox's per-video lookups.
    private(set) var watchedSet: Set<String> = []

    private var settings = AppSettings.default
    private var state = AppState.empty {
        didSet {
            if state.watchedIds != oldValue.watchedIds {
                watchedSet = Set(state.watchedIds)
            }
        }
    }

    /// The morning alarm (Core/Alarm). The UI uses it through AppModel+Alarm.swift.
    @ObservationIgnored let alarm: AlarmController
    /// Where you left off in videos watched in Stow.
    let positions: PlaybackPositions

    @ObservationIgnored private let youtube: any YouTubeService
    @ObservationIgnored private let account: any AccountService
    @ObservationIgnored private let store: Store
    @ObservationIgnored private let notifier: any UserNotifying
    @ObservationIgnored private let cookiesFile: URL
    @ObservationIgnored private var scheduler: CheckScheduler?
    @ObservationIgnored private var watchScheduler: CheckScheduler?
    @ObservationIgnored private var feedSchedulers: [CheckScheduler] = []
    /// A sync requested while one was running; it runs right after.
    @ObservationIgnored private var syncsAgain = false
    @ObservationIgnored private var scheduledMinutes: Int?
    /// A check requested while another was running; it runs right after.
    @ObservationIgnored private var pendingTrigger: CheckTrigger?
    /// Bumped by sign-in and sign-out, so a check that started before one doesn't overwrite its outcome.
    @ObservationIgnored private var authGeneration = 0
    /// settings.json's modification date when last read or written, to pick up hand edits.
    @ObservationIgnored private var settingsStamp: Date?
    /// The running pass that checks members-only videos' access (tests await it).
    @ObservationIgnored private(set) var memberAccessChecks: Task<Void, Never>?
    /// What to check once the running pass is done.
    @ObservationIgnored private var nextAccessPass: AccessPass?
    @ObservationIgnored private var lastFullAccessPass: Date?
    /// YouTube's Home and Subscriptions for the signed-in account, once read (see `readAccountFeed`).
    private(set) var accountFeeds: [AccountFeedKind: [FeedVideo]] = [:]
    /// Feeds being read because someone asked, or for the first time.
    private(set) var loadingFeeds: Set<AccountFeedKind> = []
    @ObservationIgnored private var feedReads: [AccountFeedKind: Task<Void, Never>] = [:]
    @ObservationIgnored private var feedSchedules: [AccountFeedKind: AccountFeedSchedule] = [:]
    /// The trouble last logged for a feed, so it's logged once and not every minute.
    @ObservationIgnored private var feedTrouble: [AccountFeedKind: FeedTrouble] = [:]
    /// The clock of the feeds' schedules; tests move it.
    @ObservationIgnored var feedNow: () -> Date = { .now }
    /// New members-only videos not announced yet: they wait for their access check.
    @ObservationIgnored private var unannounced: Set<String> = []
    /// At most this many lookups (a few seconds each) per pass; the rest wait for the next check.
    static let accessChecksPerPass = 15

    convenience init(youtube: any YouTubeService, account: any AccountService, alarmServices: AlarmServices) {
        self.init(youtube: youtube, account: account, store: Store(), notifier: Notifier(),
                  cookiesFile: AppPaths.cookiesFile, alarmServices: alarmServices)
    }

    /// With inert alarm services, for tests, previews and the self-test.
    convenience init(youtube: any YouTubeService, account: any AccountService, store: Store, notifier: any UserNotifying,
                     cookiesFile: URL) {
        self.init(youtube: youtube, account: account, store: store, notifier: notifier,
                  cookiesFile: cookiesFile, alarmServices: .inert)
    }

    init(youtube: any YouTubeService, account: any AccountService, store: Store, notifier: any UserNotifying,
         cookiesFile: URL, alarmServices: AlarmServices) {
        self.youtube = youtube
        self.account = account
        self.store = store
        self.notifier = notifier
        self.cookiesFile = cookiesFile
        alarm = AlarmController(services: alarmServices)
        positions = PlaybackPositions(directory: store.directory)
        alarm.host = self
    }

    /// Called once at launch: loads JSON files, applies launch-at-login, requests
    /// notification permission, refreshes sign-in state, starts the check scheduler and the
    /// alarm, and runs a first check.
    func start() {
        load()
        applyLoginItem(settings.launchAtLogin)
        scheduleChecks()
        alarm.start()
        Task {
            if !(await notifier.requestAuthorization()) {
                record(.warning, "Notifications are off for Stow (System Settings › Notifications).")
            }
        }
        watchScheduler = CheckScheduler(interval: WatchSync.interval) { [weak self] _ in
            await self?.syncWatched()
        }
        watchScheduler?.start()
        feedSchedulers = AccountFeedKind.allCases.map { feed in
            CheckScheduler(interval: .seconds(AccountFeedSchedule.interval(feed)), preventsAppNap: true) { [weak self] _ in
                await self?.readAccountFeedIfDue(feed)
            }
        }
        feedSchedulers.forEach { $0.start() }
        Task {
            await check(.launch)
            for feed in AccountFeedKind.allCases { Task { await readAccountFeedIfDue(feed) } }
            await syncWatched()
        }
    }

    /// Reads the JSON files. An unreadable file is renamed aside and replaced by defaults.
    func load() {
        let savedLog = read(store.logFile, store.loadLog) ?? []
        log += savedLog.reversed()
        settings = loadSettings() ?? .default
        settingsStamp = store.modificationDate(of: store.settingsFile)
        // Write the defaults so a fresh install has a settings.json to hand-edit.
        if settingsStamp == nil { updateSettings { _ in } }
        state = read(store.stateFile, store.loadState) ?? .empty
    }

    // MARK: Checking

    /// Checks every channel now, or right after the check that is already running.
    func checkNow() async {
        await check(.manual)
    }

    /// While a check runs, further requests are merged into one that runs right after it,
    /// since the running check may predate a sign-in or a settings edit.
    func check(_ trigger: CheckTrigger) async {
        guard !isChecking else {
            pendingTrigger = trigger
            return
        }
        isChecking = true
        defer { isChecking = false }
        var next: CheckTrigger? = trigger
        while let current = next {
            await runCheck(current)
            next = pendingTrigger
            pendingTrigger = nil
        }
    }

    private func runCheck(_ trigger: CheckTrigger) async {
        let startedAt = Date.now
        reloadSettingsIfEdited()

        let generation = authGeneration
        let refreshed = await account.refresh()
        if generation == authGeneration { applyRefreshed(refreshed) }

        let checked = channels
        let fetches = await ChannelFetch.fetchAll(
            checked, youtube: youtube,
            cookiesFile: refreshed == .signedIn ? cookiesFile : nil,
            skipMembers: skippedMembersChannels(),
            maxConcurrent: Self.maxConcurrentChannels)
        let found = apply(fetches)
        handleAuth(fetches, generation: generation)

        let fetchErrors = fetches.flatMap(\.errors)
        let authErrors = signInState == .expired ? [StowError.authExpired.logDescription] : []
        let result = CheckResult(
            trigger: trigger, startedAt: startedAt, finishedAt: .now,
            channelsChecked: checked.count, newVideos: found.count, errors: authErrors + fetchErrors)
        state.lastCheck = result
        trackFailures(fetchErrors)
        saveState()
        logCheck(result, found: found)
        announce(found)
        if let failure = fetches.first(where: \.membersFailed)?.errors.last {
            notifier.notifyProblem(title: "Members-only check is failing", body: failure)
        }
        checkMemberAccess()
    }

    /// Notifies about videos just added to the Inbox. A members-only one is announced once the
    /// account's level is known to watch it.
    private func announce(_ found: [Video]) {
        let unchecked = found.filter { $0.isMembersOnly && state.memberAccess[$0.id] == nil }
        unannounced.formUnion(unchecked.map(\.id))
        notifier.notifyNewVideos(found.filter { !isHidden($0) })
    }

    // MARK: Membership levels

    /// What the account's membership level can do with `videoId` (nil until checked, or not members-only).
    func memberAccess(videoId: String) -> MemberAccess? { state.memberAccess[videoId] }

    /// A members-only video for a higher membership level than the account's.
    func isLocked(videoId: String) -> Bool { state.memberAccess[videoId]?.isLocked == true }

    /// Members-only and not (yet) known to be watchable: kept off every list and the alarm.
    func isHidden(_ video: Video) -> Bool { video.isMembersOnly && state.memberAccess[video.id]?.canWatch != true }

    /// How long a channel whose members videos the account can't watch goes without its members feed.
    static let nonMemberRecheck: TimeInterval = 7 * 86_400

    /// Channels whose members feeds aren't fetched: the account isn't a member (checked weekly).
    func skippedMembersChannels(now: Date = .now) -> Set<String> {
        Set(state.nonMemberChannels.filter { now.timeIntervalSince($0.value) < Self.nonMemberRecheck }.keys)
    }

    /// Which members-only videos a pass looks up.
    private enum AccessPass: Equatable {
        /// Every one not known yet.
        case all
        /// Only these, just found.
        case only(Set<String>)
    }

    /// Checks, in the background, which new members-only videos the account's level can watch.
    func checkMemberAccess() { checkMemberAccess(.all) }

    /// While a pass runs, the next one waits for it.
    private func checkMemberAccess(_ pass: AccessPass) {
        guard signInState == .signedIn else { return }
        if pass == .all { lastFullAccessPass = feedNow() }
        guard memberAccessChecks == nil else {
            nextAccessPass = switch (nextAccessPass, pass) {
            case (.all, _), (_, .all): .all
            case (.only(let waiting), .only(let ids)): .only(waiting.union(ids))
            case (nil, _): pass
            }
            return
        }
        let pending = unknownAccess(pass)
        guard !pending.isEmpty else { return }
        memberAccessChecks = Task { [weak self] in
            await self?.checkMemberAccess(pending)
            while let self, let next = nextAccessPass {
                nextAccessPass = nil
                await checkMemberAccess(unknownAccess(next))
            }
            self?.memberAccessChecks = nil
        }
    }

    /// The videos of a pass, at most `accessChecksPerPass`.
    private func unknownAccess(_ pass: AccessPass) -> [(id: String, label: String)] {
        var seen = Set<String>()
        let videos = (state.inbox.map(\.video) + state.recentVideos.values.flatMap { $0 })
            .filter { $0.isMembersOnly }
            .map { (id: $0.id, label: "\($0.channelTitle): “\($0.title)”") }
        var pending = (videos + feedMembersVideos)
            .filter { state.memberAccess[$0.id] == nil && seen.insert($0.id).inserted }
        if case .only(let ids) = pass { return Array(pending.filter { ids.contains($0.id) }.prefix(Self.accessChecksPerPass)) }
        // Ones found watchable before "public now" was told apart are asked again, once.
        let recheck = state.accessRechecked ? [] : videos.filter { state.memberAccess[$0.id] == .watchable && seen.insert($0.id).inserted }
        if !state.accessRechecked, pending.count + recheck.count <= Self.accessChecksPerPass { state.accessRechecked = true }
        pending += recheck
        return Array(pending.prefix(Self.accessChecksPerPass))
    }

    /// Members-only videos in YouTube's Home and Subscriptions: hidden there too until checked.
    private var feedMembersVideos: [(id: String, label: String)] {
        accountFeeds.values.flatMap { $0 }.filter(\.isMembersOnly)
            .map { (id: $0.id, label: "\($0.channelTitle): “\($0.title)”") }
    }

    private func checkMemberAccess(_ videos: [(id: String, label: String)]) async {
        var changed = false
        var watchable: [String] = []
        for video in videos {
            guard signInState == .signedIn else { break }
            do {
                let access = try await youtube.memberAccess(videoId: video.id, cookiesFile: cookiesFile)
                state.memberAccess[video.id] = access
                changed = true
                if case .locked(let level) = access {
                    record(.info, "\(video.label) needs \(level.map { "the “\($0)” membership level" } ?? "a higher membership level"); it's hidden.")
                } else if access.canWatch, unannounced.contains(video.id) {
                    watchable.append(video.id)
                }
                unannounced.remove(video.id)
            } catch StowError.authExpired {
                markExpired("YouTube rejected the saved sign-in; members-only videos can't be checked reliably.")
                break
            } catch {
                continue   // Asked again on the next check.
            }
        }
        guard changed else { return }
        updateMembership()
        let announce = state.inbox.map(\.video).filter { watchable.contains($0.id) }
        if !announce.isEmpty { notifier.notifyNewVideos(announce) }
        // Forget videos that are gone everywhere (only known once both feeds have been read).
        if AccountFeedKind.allCases.allSatisfy({ accountFeeds[$0] != nil }) {
            let known = Set(state.inbox.map(\.id) + state.recentVideos.values.flatMap { $0.map(\.id) } + feedMembersVideos.map(\.id))
            state.memberAccess = state.memberAccess.filter { known.contains($0.key) }
        }
        saveState()
    }

    /// A channel whose members videos are all "join this channel" (none watchable) isn't one the
    /// account is a member of: its members feed is skipped until the weekly look. One watchable
    /// video makes it a member's channel again.
    private func updateMembership(now: Date = .now) {
        let videos = state.inbox.map(\.video) + state.recentVideos.values.flatMap { $0 }
        for (channelId, members) in Dictionary(grouping: videos.filter(\.isMembersOnly), by: \.channelId) {
            let access = members.compactMap { state.memberAccess[$0.id] }
            if access.contains(.watchable) {
                state.nonMemberChannels[channelId] = nil
            } else if access.contains(.locked(level: nil)), !skippedMembersChannels(now: now).contains(channelId) {
                state.nonMemberChannels[channelId] = now
                let title = channels.first { $0.id == channelId }?.title ?? channelId
                record(.info, "\(title): the account isn't a member, so its members-only videos are hidden and its members feed is checked weekly.")
            }
        }
    }

    /// Notifies once checks have failed `failureNotifyStreak` times in a row (e.g. the RSS feeds
    /// are down), and logs when they recover.
    private func trackFailures(_ errors: [String]) {
        guard let first = errors.first else {
            if state.failedCheckStreak >= Self.failureNotifyStreak { record(.info, "Checks are working again.") }
            state.failedCheckStreak = 0
            return
        }
        state.failedCheckStreak += 1
        if state.failedCheckStreak >= Self.failureNotifyStreak {
            notifier.notifyProblem(
                title: "New-video checks are failing",
                body: "\(state.failedCheckStreak) checks in a row had errors. \(first)")
        }
    }

    /// Diffs fetched feeds against seen ids, updates state and returns the videos added to the Inbox.
    private func apply(_ fetches: [ChannelFetch]) -> [Video] {
        var found: [Video] = []
        for fetch in fetches where !fetch.sources.isEmpty {
            // The channel may have been removed while its feeds were loading.
            guard let channel = channels.first(where: { $0.id == fetch.channel.id }) else { continue }
            let sources = fetch.sources.mapValues { $0.map { normalized($0, channel: channel) } }
            let diff = VideoDiffer.diff(
                sources: sources, seen: state.seenVideoIds[channel.id],
                checkedFeeds: Set(state.checkedFeeds[channel.id] ?? []))
            state.seenVideoIds[channel.id] = diff.seenVideoIds
            state.recentVideos[channel.id] = Self.mergeRecent(
                state.recentVideos[channel.id] ?? [], with: sources.values.flatMap { $0 })
            dateInbox(from: sources.values.flatMap { $0 })
            state.checkedFeeds[channel.id] = FeedKind.allCases.filter(diff.checkedFeeds.contains)
            found += diff.newVideos
        }
        return file(found)
    }

    /// Puts new videos in the Inbox and returns the ones added.
    private func file(_ found: [Video]) -> [Video] {
        // Watched on YouTube before Stow found it: straight to Recent, already watched.
        let history = Set(state.youTubeHistory)
        let watchedAlready = found.filter { history.contains($0.id) }.map(\.id)
        state.watchedIds = Self.prepending(watchedAlready, to: state.watchedIds, limit: Self.watchedLimit)
        return addToInbox(found.filter { !history.contains($0.id) })
    }

    /// Fresh feed entries replace stored ones (titles change); videos that dropped out of a feed
    /// stay until the cap pushes them out.
    private static func mergeRecent(_ stored: [Video], with fetched: [Video]) -> [Video] {
        var byId = Dictionary(stored.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        for video in fetched { byId[video.id] = byId[video.id].map { merged(video, over: $0) } ?? video }
        return Array(byId.values
            .sorted { ($0.publishedAt ?? .distantPast) > ($1.publishedAt ?? .distantPast) }
            .prefix(recentPerChannel))
    }

    /// `fresh` with what only the stored entry knows: its length (RSS has none), that it was a
    /// stream, and its date when the fresh one is missing or only approximate.
    private static func merged(_ fresh: Video, over stored: Video) -> Video {
        var video = fresh
        if fresh.publishedAt == nil || (fresh.hasApproximateDate == true && stored.publishedAt != nil) {
            video.publishedAt = stored.publishedAt
            video.hasApproximateDate = stored.hasApproximateDate
        }
        video.duration = fresh.duration ?? stored.duration
        if fresh.liveStatus == .unknown, stored.liveStatus == .wasLive { video.liveStatus = .wasLive }
        return video
    }

    /// Inbox videos found on YouTube's Subscriptions page get the exact date and the original title
    /// (YouTube's pages translate some) from their channel's feed.
    private func dateInbox(from fetched: [Video]) {
        let exact = Dictionary(fetched.filter { $0.publishedAt != nil && $0.hasApproximateDate != true }.map { ($0.id, $0) },
                               uniquingKeysWith: { first, _ in first })
        for index in state.inbox.indices where state.inbox[index].video.hasApproximateDate == true {
            guard let video = exact[state.inbox[index].id] else { continue }
            state.inbox[index].video.publishedAt = video.publishedAt
            state.inbox[index].video.title = video.title
            state.inbox[index].video.hasApproximateDate = nil
        }
    }

    /// Uses the channel's (hand-editable) title and id, whatever the feed reported.
    private func normalized(_ video: Video, channel: Channel) -> Video {
        var video = video
        video.channelId = channel.id
        video.channelTitle = channel.title
        return video
    }

    private func addToInbox(_ videos: [Video]) -> [Video] {
        var ids = Set(state.inbox.map(\.id))
        // Undated videos (members feed) were only just found, so they sort as newest.
        let added = videos
            .sorted { ($0.publishedAt ?? .distantFuture) > ($1.publishedAt ?? .distantFuture) }
            .filter { ids.insert($0.id).inserted }
        let foundAt = Date.now
        state.inbox = Array((added.map { InboxItem(video: $0, foundAt: foundAt) } + state.inbox).prefix(Self.inboxLimit))
        return added
    }

    /// Applies what the web data store says. `.expired` sticks until a members feed accepts the
    /// cookies again or the user signs in or out.
    private func applyRefreshed(_ refreshed: SignInState) {
        switch (signInState, refreshed) {
        case (.expired, _):
            break
        case (.signedIn, .signedOut):
            // Nobody signed out here, so YouTube ended the session (it clears LOGIN_INFO).
            markExpired("YouTube ended the saved sign-in; members-only videos can't be checked.")
        default:
            signInState = refreshed
        }
    }

    private func handleAuth(_ fetches: [ChannelFetch], generation: Int) {
        guard generation == authGeneration else { return }
        if fetches.contains(where: \.authExpired) {
            markExpired("YouTube rejected the saved sign-in; members-only videos can't be checked reliably.")
        } else if signInState == .expired, fetches.contains(where: \.membersSucceeded) {
            signInState = .signedIn
            record(.info, "YouTube sign-in works again.")
        }
    }

    private func markExpired(_ message: String) {
        guard signInState != .expired else { return }
        signInState = .expired
        record(.error, message)
        notifier.notifyProblem(
            title: "YouTube sign-in expired",
            body: "Members-only videos can't be checked until you sign in again in Stow Settings › Account.")
    }

    private func logCheck(_ result: CheckResult, found: [Video]) {
        let seconds = result.finishedAt.timeIntervalSince(result.startedAt).formatted(.number.precision(.fractionLength(1)))
        var entries = [LogEntry(
            level: result.isOK ? .info : .warning,
            message: "Check (\(result.trigger.rawValue)): \(result.channelsChecked) channels, \(result.newVideos) new, \(result.errors.count) errors, \(seconds)s")]
        entries += found.map { LogEntry(level: .info, message: Self.describeNew($0)) }
        entries += result.errors.map { LogEntry(level: .error, message: $0) }
        record(entries)
    }

    private static func describeNew(_ video: Video) -> String {
        "\(video.channelTitle): new\(video.isMembersOnly ? " members-only" : "") video “\(video.title)” (\(video.id))"
    }

    // MARK: Channels

    /// Resolves and adds a channel, then seeds it (2 newest -> Inbox, rest seen).
    /// Throws `StowError` (e.g. `.channelAlreadyAdded`, `.channelNotFound`).
    @discardableResult
    func addChannel(input: String, morning: Bool = true) async throws -> Channel {
        let info: ChannelInfo
        do {
            info = try await youtube.resolveChannel(input: input.trimmingCharacters(in: .whitespacesAndNewlines))
        } catch {
            record(.warning, "Couldn't add “\(input)”: \(error.logDescription)")
            throw error
        }
        reloadSettingsIfEdited()
        if let existing = channels.first(where: { $0.id == info.id }) {
            throw StowError.channelAlreadyAdded(existing.title)
        }
        let channel = Channel(info: info, morning: morning)
        updateSettings { $0.channels.append(channel) }
        record(.info, "Added channel \(channel.title) (\(channel.id)).")
        await seed([channel])
        return channel
    }

    /// Adds the picked subscriptions (skipping ones already added) and seeds each.
    func addSubscriptions(_ picked: [ChannelInfo]) async {
        reloadSettingsIfEdited()
        var ids = Set(channels.map(\.id))
        let added = picked.filter { ids.insert($0.id).inserted }.map { Channel(info: $0) }
        guard !added.isEmpty else { return }
        updateSettings { $0.channels += added }
        record(.info, "Added \(added.count) channels from subscriptions: \(added.map(\.title).joined(separator: ", ")).")
        await seed(added)
    }

    /// Fetches newly added channels so the first-add rule puts their 2 newest videos in the Inbox.
    private func seed(_ added: [Channel]) async {
        let generation = authGeneration
        let fetches = await ChannelFetch.fetchAll(
            added, youtube: youtube,
            cookiesFile: signInState == .signedIn ? cookiesFile : nil,
            maxConcurrent: Self.maxConcurrentChannels)
        let found = apply(fetches)
        handleAuth(fetches, generation: generation)
        saveState()
        var entries = [LogEntry(level: .info, message: "Seeded (\(CheckTrigger.channelAdded.rawValue)) \(added.count) channels: \(found.count) videos to the Inbox")]
        entries += fetches.flatMap(\.errors).map { LogEntry(level: .warning, message: $0) }
        record(entries)
    }

    func removeChannel(id: String) {
        guard let channel = channels.first(where: { $0.id == id }) else { return }
        updateSettings { $0.channels.removeAll { $0.id == id } }
        // Forgetting seen ids means re-adding the channel applies the first-add rule again.
        state.seenVideoIds[id] = nil
        state.checkedFeeds[id] = nil
        state.recentVideos[id] = nil
        state.inbox.removeAll { $0.video.channelId == id }
        saveState()
        record(.info, "Removed channel \(channel.title) (\(id)).")
    }

    /// Moves a channel to just before `target` (or to the end when `target` is nil). The channel
    /// order is shared by the Inbox's Recent rows and the Channels list.
    func moveChannel(id: String, before target: String?) {
        guard id != target else { return }
        updateSettings { settings in
            guard let from = settings.channels.firstIndex(where: { $0.id == id }) else { return }
            let channel = settings.channels.remove(at: from)
            let to = target.flatMap { t in settings.channels.firstIndex(where: { $0.id == t }) } ?? settings.channels.endIndex
            settings.channels.insert(channel, at: to)
        }
    }

    func setMorning(_ on: Bool, channelId: String) {
        updateChannel(channelId) { $0.morning = on }
    }

    private func updateChannel(_ id: String, _ change: (inout Channel) -> Void) {
        updateSettings { settings in
            if let index = settings.channels.firstIndex(where: { $0.id == id }) { change(&settings.channels[index]) }
        }
    }

    // MARK: Account

    /// The signed-in user's subscriptions for the picker. Throws `.notSignedIn`.
    func loadSubscriptions() async throws -> [ChannelInfo] {
        do {
            return try await account.fetchSubscriptions()
        } catch {
            if case StowError.notSignedIn = error { applyRefreshed(.signedOut) }
            record(.warning, "Couldn't load subscriptions: \(error.logDescription)")
            throw error
        }
    }

    func signIn() async {
        guard await account.signIn() else {
            record(.info, "Sign-in window closed without signing in.")
            return
        }
        authGeneration += 1
        forgetAccountFeeds()
        signInState = .signedIn
        record(.info, "Signed in to YouTube.")
        for feed in AccountFeedKind.allCases { Task { await readAccountFeedIfDue(feed) } }
        await check(.signIn)
        await syncWatched()
    }

    func signOut() async {
        await account.signOut()
        authGeneration += 1
        forgetAccountFeeds()
        signInState = .signedOut
        record(.info, "Signed out of YouTube.")
    }

    // MARK: Inbox

    /// Removes one item from the Inbox (mark as seen).
    func dismissInbox(videoId: String) {
        state.inbox.removeAll { $0.id == videoId }
        saveState()
    }

    func dismissAllInbox() {
        state.inbox.removeAll()
        saveState()
    }

    // MARK: Watched

    var syncsWatchedWithYouTube: Bool { settings.syncWatchedWithYouTube }
    var lastWatchSync: Date? { state.lastWatchSync }

    func isWatched(videoId: String) -> Bool {
        watchedSet.contains(videoId)
    }

    /// Marking a video watched moves it out of New and, when syncing, tells YouTube.
    /// Unwatching only changes Stow: YouTube can't unwatch without deleting history.
    func setWatched(_ watched: Bool, videoId: String) {
        guard watched != isWatched(videoId: videoId) else { return }
        if watched {
            state.watchedIds = Self.prepending([videoId], to: state.watchedIds, limit: Self.watchedLimit)
            state.inbox.removeAll { $0.id == videoId }
            if settings.syncWatchedWithYouTube { state.pendingYouTubeWatched.append(videoId) }
        } else {
            state.watchedIds.removeAll { $0 == videoId }
            state.pendingYouTubeWatched.removeAll { $0 == videoId }
        }
        saveState()
        if watched { Task { await syncWatched() } }
    }

    func setSyncWatchedWithYouTube(_ on: Bool) {
        updateSettings { $0.syncWatchedWithYouTube = on }
        if on {
            Task { await syncWatched() }
        } else {
            state.pendingYouTubeWatched.removeAll()
            watchSyncError = nil
            saveState()
        }
    }

    /// Sends Stow's watched marks to YouTube, then reads the watch history and marks what was
    /// watched on YouTube since the last sync. Needs the YouTube sign-in.
    func syncWatched() async {
        guard settings.syncWatchedWithYouTube, signInState == .signedIn else { return }
        guard !isSyncingWatched else {
            syncsAgain = true
            return
        }
        isSyncingWatched = true
        defer { isSyncingWatched = false }
        repeat {
            syncsAgain = false
            await runWatchSync()
        } while syncsAgain && signInState == .signedIn
    }

    private func runWatchSync() async {
        let generation = authGeneration
        do {
            try await pushWatched()
            let history = try await youtube.fetchWatchHistory(cookiesFile: cookiesFile, limit: WatchSync.historyLimit)
            guard generation == authGeneration, settings.syncWatchedWithYouTube else { return }
            if history.cookiesRejected { throw StowError.authExpired }
            let isFirstSync = state.lastWatchSync == nil
            applyWatchedOnYouTube(WatchSync.newlyWatched(history: history.videoIds, previous: state.youTubeHistory),
                                  isFirstSync: isFirstSync)
            state.youTubeHistory = history.videoIds
            state.lastWatchSync = .now
            saveState()
            if watchSyncError != nil { record(.info, "Watched sync with YouTube works again.") }
            watchSyncError = nil
        } catch {
            guard generation == authGeneration else { return }
            if case StowError.authExpired = error {
                markExpired("YouTube rejected the saved sign-in; watched videos can't sync.")
            }
            let message = error.logDescription
            if watchSyncError != message { record(.warning, "Couldn't sync watched videos with YouTube: \(message)") }
            watchSyncError = message
        }
    }

    /// Marks queued videos watched on YouTube, oldest first. One that no longer exists is dropped.
    private func pushWatched() async throws {
        for videoId in state.pendingYouTubeWatched.prefix(WatchSync.pushesPerSync) {
            do {
                try await youtube.markWatched(videoId: videoId, cookiesFile: cookiesFile)
            } catch StowError.processFailed(_, _, let stderr) where YTDLP.classify(stderr: stderr) == .unavailable {
                record(.warning, "Couldn't mark \(videoId) watched on YouTube: it's unavailable.")
            }
            state.pendingYouTubeWatched.removeAll { $0 == videoId }
            saveState()
        }
    }

    /// Videos in the Inbox or Recent that were watched on YouTube become watched here.
    private func applyWatchedOnYouTube(_ ids: [String], isFirstSync: Bool) {
        let known = Dictionary(
            (state.inbox.map(\.video) + state.recentVideos.values.flatMap { $0 }).map { ($0.id, $0) },
            uniquingKeysWith: { first, _ in first })
        let newly = ids.filter { known[$0] != nil && !watchedSet.contains($0) }
        guard !newly.isEmpty else { return }
        state.watchedIds = Self.prepending(newly, to: state.watchedIds, limit: Self.watchedLimit)
        let watched = Set(newly)
        state.inbox.removeAll { watched.contains($0.id) }
        if isFirstSync {
            record(.info, "Watched on YouTube: \(newly.count) videos from your channels.")
        } else {
            record(newly.compactMap { known[$0] }.map {
                LogEntry(level: .info, message: "\($0.channelTitle): watched on YouTube “\($0.title)” (\($0.id))")
            })
        }
    }

    // MARK: Alarm

    var alarmSettings: AlarmSettings { settings.alarm }
    var lastAlarmRun: AlarmRunRecord? { state.lastAlarmRun }

    /// Saves right away; the alarm re-plans. Sliders should call this when editing ends.
    func updateAlarmSettings(_ change: (inout AlarmSettings) -> Void) {
        updateSettings { change(&$0.alarm) }
    }

    // MARK: Launch at login

    func setLaunchAtLogin(_ on: Bool) {
        updateSettings { $0.launchAtLogin = on }
        applyLoginItem(on)
    }

    /// settings.json is the source of truth, so a hand edit of launchAtLogin applies at next launch.
    private func applyLoginItem(_ on: Bool) {
        do {
            try LoginItem.setEnabled(on)
        } catch {
            record(.error, "Couldn't \(on ? "enable" : "disable") launch at login: \(error.logDescription)")
        }
        if on, LoginItem.needsApproval {
            record(.warning, "Approve Stow in System Settings › General › Login Items to launch it at login.")
        }
        launchAtLogin = LoginItem.isEnabled
    }

    // MARK: Persistence

    private func read<T>(_ file: URL, _ load: () throws -> T) -> T? {
        do {
            return try load()
        } catch {
            let moved = try? store.quarantine(file)
            let message = "Couldn't read \(file.lastPathComponent): \(error.logDescription). "
                + "Saved it as \(moved?.lastPathComponent ?? "?") and continued with defaults."
            record(.error, message)
            notifier.notifyProblem(title: "Stow couldn't read \(file.lastPathComponent)", body: message)
            return nil
        }
    }

    /// Picks up edits made to settings.json while the app is running.
    private func reloadSettingsIfEdited() {
        let stamp = store.modificationDate(of: store.settingsFile)
        guard stamp != settingsStamp else { return }
        if let stamp, Date.now.timeIntervalSince(stamp) < Self.settingsSettleTime, (try? store.loadSettings()) == nil { return }
        // A broken edit is moved aside by `read`; keep the settings we have rather than defaults.
        if let edited = loadSettings() {
            settings = edited
            record(.info, "Reloaded settings.json after it was edited.")
            if scheduler != nil { scheduleChecks() }
            alarm.settingsDidChange()
        }
        settingsStamp = store.modificationDate(of: store.settingsFile)
    }

    /// settings.json, reporting values that were replaced by defaults or ignored.
    private func loadSettings() -> AppSettings? {
        let issues = SettingsIssues()
        let loaded = read(store.settingsFile) { try store.loadSettings(issues: issues) }
        if !issues.messages.isEmpty {
            let message = "settings.json: " + issues.messages.joined(separator: " ")
            record(.warning, message)
            notifier.notifyProblem(title: "Some settings in settings.json couldn't be used", body: message)
        }
        return loaded
    }

    /// (Re)starts the scheduler when the check interval changed.
    private func scheduleChecks() {
        let minutes = max(Self.minimumCheckIntervalMinutes, settings.checkIntervalMinutes)
        guard minutes != scheduledMinutes else { return }
        scheduledMinutes = minutes
        scheduler?.stop()
        scheduler = CheckScheduler(interval: .seconds(minutes * 60)) { [weak self] trigger in
            await self?.check(trigger)
        }
        scheduler?.start()
    }

    private func updateSettings(_ change: (inout AppSettings) -> Void) {
        reloadSettingsIfEdited()
        change(&settings)
        do {
            try store.save(settings)
        } catch {
            record(.error, "Couldn't save settings.json: \(error.logDescription)")
        }
        settingsStamp = store.modificationDate(of: store.settingsFile)
        alarm.settingsDidChange()
    }

    private func saveState() {
        do {
            try store.save(state)
        } catch {
            record(.error, "Couldn't save state.json: \(error.logDescription)")
        }
    }

    private func record(_ level: LogLevel, _ message: String) {
        record([LogEntry(level: level, message: message)])
    }

    /// `entries` in chronological order.
    private func record(_ entries: [LogEntry]) {
        log = Array((entries.reversed() + log).prefix(Store.logLimit))
        // A failing log write is only reported in the in-memory log, to avoid recursion.
        do {
            try store.save(log: log.reversed())
        } catch {
            log.insert(LogEntry(level: .error, message: "Couldn't save log.json: \(error.logDescription)"), at: 0)
        }
    }
}

extension AppModel: AlarmHost {
    func currentSettings() -> AppSettings {
        reloadSettingsIfEdited()
        return settings
    }

    var currentState: AppState { state }

    var playbackCookiesFile: URL? {
        guard signInState != .signedOut, FileManager.default.fileExists(atPath: cookiesFile.path) else { return nil }
        return cookiesFile
    }

    func refreshForAlarm() async {
        await check(.alarm)
        // A check that was already running queued this one and returned at once.
        while isChecking { try? await Task.sleep(for: .milliseconds(500)) }
    }

    func recordAlarmRun(_ run: AlarmRunRecord, watchedIds: [String]) {
        state.lastAlarmRun = run
        if run.trigger == .scheduled {
            state.lastScheduledAlarm = max(state.lastScheduledAlarm ?? run.scheduledFor, run.scheduledFor)
        }
        // A test run only uses up the videos it played to the end, so it doesn't take the morning's.
        let used = run.trigger == .scheduled ? run.videoIds : watchedIds
        state.alarmPlayedIds = Self.prepending(used, to: state.alarmPlayedIds, limit: Self.alarmPlayedLimit)
        let newlyWatched = watchedIds.filter { !watchedSet.contains($0) }
        state.watchedIds = Self.prepending(watchedIds, to: state.watchedIds, limit: Self.watchedLimit)
        if settings.syncWatchedWithYouTube { state.pendingYouTubeWatched += newlyWatched }
        let played = Set(used)
        state.inbox.removeAll { played.contains($0.id) }
        saveState()
        if !newlyWatched.isEmpty { Task { await syncWatched() } }
    }

    func logAlarm(_ level: LogLevel, _ message: String) {
        record(level, message)
    }

    func notifyAlarmProblem(title: String, body: String) {
        notifier.notifyProblem(title: title, body: body)
    }

    /// `ids` first (in their order), then the rest of `list` without duplicates, capped.
    private static func prepending(_ ids: [String], to list: [String], limit: Int) -> [String] {
        var seen = Set<String>()
        return Array((ids + list).filter { seen.insert($0).inserted }.prefix(limit))
    }
}

// MARK: YouTube's Home and Subscriptions

extension AppModel {
    private enum FeedTrouble { case offline, unreadable, slowDown }

    /// Members-only videos in the feeds are looked up at a feed's first read, then this often:
    /// each lookup is a yt-dlp run, and the feeds are read every minute.
    private static let feedAccessInterval: TimeInterval = 15 * 60
    /// Home's page has about 20 videos: until there are this many, yt-dlp adds what's below them.
    private static let enoughOfHome = 100

    /// The minute timer (5 minutes for Home), waking up, and opening the section.
    func readAccountFeedIfDue(_ feed: AccountFeedKind) async {
        let schedule = feedSchedules[feed] ?? AccountFeedSchedule()
        // The timer is a little early or late; that mustn't skip a turn.
        guard feedReads[feed] == nil, !schedule.isBackingOff(feedNow()),
              !schedule.isFresh(feed, feedNow().addingTimeInterval(AccountFeedSchedule.interval(feed) / 4)) else { return }
        await readAccountFeed(feed, asked: false)
    }

    /// The Refresh button: reads now, or waits for the read under way.
    func refreshAccountFeed(_ feed: AccountFeedKind) async {
        if let running = feedReads[feed] { return await running.value }
        await readAccountFeed(feed, asked: true)
    }

    private func readAccountFeed(_ feed: AccountFeedKind, asked: Bool) async {
        guard signInState == .signedIn, let cookiesFile = playbackCookiesFile else { return }
        let generation = authGeneration
        let task = Task { await self.read(feed, cookiesFile: cookiesFile, asked: asked, generation: generation) }
        feedReads[feed] = task
        if asked || accountFeeds[feed] == nil { loadingFeeds.insert(feed) }
        await task.value
        // Signed in or out meanwhile: there may be a newer read.
        guard generation == authGeneration else { return }
        feedReads[feed] = nil
        loadingFeeds.remove(feed)
    }

    private func forgetAccountFeeds() {
        feedReads.values.forEach { $0.cancel() }
        feedReads = [:]
        loadingFeeds = []
        accountFeeds = [:]
        feedSchedules = [:]
        feedTrouble = [:]
    }

    private func read(_ feed: AccountFeedKind, cookiesFile: URL, asked: Bool, generation: Int) async {
        func schedule(_ change: (inout AccountFeedSchedule) -> Void) { change(&feedSchedules[feed, default: AccountFeedSchedule()]) }
        let isFallbackDue = asked || (feedSchedules[feed] ?? AccountFeedSchedule()).isFallbackDue(feedNow())
        do {
            let videos = try await youtube.fetchFeedPage(feed, cookiesFile: cookiesFile)
            guard generation == authGeneration else { return }
            schedule { $0.loaded(feedNow(), page: true) }
            if feedTrouble.removeValue(forKey: feed) != nil { record(.info, "Reading YouTube's \(Self.name(feed)) works again.") }
            take(videos, from: feed)
            guard feed == .home, (accountFeeds[feed] ?? []).count < Self.enoughOfHome, isFallbackDue else { return }
            schedule { $0.startedFallback(feedNow()) }
            // A bonus: without it Home is just shorter.
            guard let more = try? await youtube.fetchAccountFeed(feed, cookiesFile: cookiesFile, limit: AccountFeedMerge.limit),
                  generation == authGeneration else { return }
            accountFeeds[feed] = AccountFeedMerge.merge(accountFeeds[feed] ?? [], over: more, feed)
            checkMemberAccess(.all)
        } catch {
            guard generation == authGeneration, !(error is CancellationError) else { return }
            switch error {
            case StowError.slowDown:
                schedule { $0.slowedDown(feedNow()) }
                let minutes = Int((feedSchedules[feed]?.backoff ?? 0) / 60)
                note(.slowDown, feed, "\(error.logDescription) Next try in \(minutes) minutes.", always: true)
            case StowError.network:
                note(.offline, feed, error.logDescription)
            default:
                // A new page layout, or a page that says signed out: yt-dlp knows better.
                note(.unreadable, feed, "\(error.logDescription) Using yt-dlp every \(Int(AccountFeedSchedule.fallbackInterval / 60)) minutes instead.")
                guard isFallbackDue else { return }
                schedule { $0.startedFallback(feedNow()) }
                await readThroughYTDLP(feed, cookiesFile: cookiesFile, generation: generation)
            }
        }
    }

    private func readThroughYTDLP(_ feed: AccountFeedKind, cookiesFile: URL, generation: Int) async {
        do {
            let videos = try await youtube.fetchAccountFeed(feed, cookiesFile: cookiesFile, limit: AccountFeedMerge.limit)
            guard generation == authGeneration else { return }
            feedSchedules[feed, default: AccountFeedSchedule()].loaded(feedNow(), page: false)
            take(videos, from: feed)
        } catch {
            guard generation == authGeneration, !(error is CancellationError) else { return }
            if case StowError.authExpired = error {
                markExpired("YouTube rejected the saved sign-in; Home and Subscriptions can't be read.")
            } else {
                record(.warning, "Couldn't read YouTube's \(Self.name(feed)) with yt-dlp: \(error.logDescription)")
            }
        }
    }

    private static func name(_ feed: AccountFeedKind) -> String { feed == .home ? "Home" : "Subscriptions" }

    /// Logs a feed's trouble when it starts or changes, not at every read.
    private func note(_ trouble: FeedTrouble, _ feed: AccountFeedKind, _ message: String, always: Bool = false) {
        guard always || feedTrouble[feed] != trouble else { return }
        feedTrouble[feed] = trouble
        record(.warning, "Couldn't read YouTube's \(Self.name(feed)): \(message)")
    }

    private func take(_ videos: [FeedVideo], from feed: AccountFeedKind) {
        let isFirst = accountFeeds[feed] == nil
        let merged = AccountFeedMerge.merge(videos, over: accountFeeds[feed] ?? [], feed)
        // Usually nothing is new: then nothing on screen is redrawn.
        if merged != accountFeeds[feed] { accountFeeds[feed] = merged }
        let found = feed == .subscriptions ? takeNewVideos(from: videos) : []
        let isDue = lastFullAccessPass.map { feedNow().timeIntervalSince($0) >= Self.feedAccessInterval } ?? true
        if isFirst || isDue {
            checkMemberAccess(.all)
        } else {
            let members = Set(found.filter(\.isMembersOnly).map(\.id))
            if !members.isEmpty { checkMemberAccess(.only(members)) }
        }
    }

    /// Followed channels' new videos on YouTube's Subscriptions page, filed and announced like a
    /// check's. They count as seen, so the channel's own check doesn't bring them again.
    private func takeNewVideos(from feed: [FeedVideo]) -> [Video] {
        let byChannel = Dictionary(grouping: feed, by: \.channelId)
        var new: [Video] = []
        for channel in channels {
            guard let listed = byChannel[channel.id] else { continue }
            let recent = state.recentVideos[channel.id] ?? []
            let videos = VideoDiffer.newOnSubscriptions(
                listed.map { normalized($0.video(), channel: channel) }, seen: state.seenVideoIds[channel.id],
                checkedFeeds: Set(state.checkedFeeds[channel.id] ?? []), newestKnown: recent.compactMap(\.publishedAt).max(), now: feedNow())
            guard !videos.isEmpty else { continue }
            state.seenVideoIds[channel.id] = VideoDiffer.seen(videos.map(\.id), before: state.seenVideoIds[channel.id] ?? [])
            state.recentVideos[channel.id] = Self.mergeRecent(recent, with: videos)
            new += videos
        }
        guard !new.isEmpty else { return [] }
        let found = file(new)
        saveState()
        record(found.map { LogEntry(level: .info, message: Self.describeNew($0)) })
        announce(found)
        return found
    }

    /// The account's Home recommendations, members-only ones only when the account can watch them.
    var homeVideos: [Video] { shown(accountFeeds[.home] ?? []) }

    /// YouTube's Subscriptions feed merged with every followed channel's videos, newest first.
    var subscriptionVideos: [Video] {
        let channelVideos = state.inbox.map(\.video) + state.recentVideos.values.flatMap { $0 }
        return Feeds.subscriptions(feed: shown(accountFeeds[.subscriptions] ?? []), channelVideos: channelVideos)
            .filter { !isHidden($0) && $0.liveStatus != .live }
    }

    private func shown(_ feed: [FeedVideo]) -> [Video] {
        let known = Dictionary((state.inbox.map(\.video) + state.recentVideos.values.flatMap { $0 }).map { ($0.id, $0) },
                               uniquingKeysWith: { first, _ in first })
        return feed.map { $0.video(knownDate: known[$0.id]?.publishedAt) }
            .filter { !isHidden($0) && $0.liveStatus != .live }
    }
}
