import Foundation
import Observation
import os

/// The app's state: the followed channels and their videos, YouTube's feeds, searches and channel
/// pages, and what this phone downloaded. Views read it directly (it's @Observable).
///
/// `standalone` follows the channels and reads YouTube. Call `start()` once at launch,
/// `setActive(_:)` as the scene becomes active or leaves the screen (YouTube's feeds and the
/// channels are read while it's active), `pullToRefresh()` for pull-to-refresh, and
/// `backgroundRefresh()` from a BGAppRefreshTask.
@MainActor
@Observable
public final class Repository {
    public let prefs: Prefs
    public let local: LocalStore
    /// Where you left off in streamed videos.
    public let positions: PositionStore
    public let playlistStore: PlaylistStore
    /// What you watched on this phone, for the You tab.
    public let watchHistory: WatchHistory
    public let stats: WatchStats
    public let downloads: DownloadManager
    /// The phone's channels, checks and YouTube sign-in.
    public let standalone: StandaloneEngine
    @ObservationIgnored public let youtube: YouTubeTool
    /// The titles in the language picked in Settings, where the lists gave others.
    @ObservationIgnored private let titles: VideoTitles
    /// Every video of `items` as its list gave it, in `itemOrder`.
    @ObservationIgnored private var listed: [Video] = []
    /// Stream lookups, kept until YouTube's URLs expire, and looked up ahead of a tap.
    @ObservationIgnored public let streams = StreamCache { _, _ in throw CancellationError() }
    public let isDemo: Bool

    /// The followed channels, in your order.
    public private(set) var channels: [Channel] = []
    /// YouTube's own Home and Subscriptions, as last read.
    public private(set) var youtubeFeeds = YouTubeFeeds()
    public private(set) var groups: [ChannelGroup] = []
    /// Every known video (recent on a channel, in YouTube's feeds, downloaded, or found by a
    /// search or channel page), by id. No Shorts unless downloaded.
    public private(set) var items: [String: VideoItem] = [:]
    /// `items`' ids in the order they were first seen (YouTube's feeds first).
    public private(set) var itemOrder: [String] = []
    /// Channel pages loaded on the phone (this run of the app), by channel id.
    public private(set) var channelPages: [String: ChannelPage] = [:]

    @ObservationIgnored private var searchedOrder: [String] = []
    @ObservationIgnored private var searched: [String: Video] = [:]
    /// What runs while the app is on screen: YouTube's Subscriptions and Home, and the channel checks.
    @ObservationIgnored private var loops: [Task<Void, Never>] = []
    @ObservationIgnored private var started = false
    @ObservationIgnored private let directory: URL
    /// Set only while this phone holds a pairing with the Mac from an older version.
    @ObservationIgnored private var macHandover: MacHandoverSource?
    @ObservationIgnored private var handingOver: Task<Void, Never>?
    /// YouTube signed the phone out (the app posts a notification).
    @ObservationIgnored public var onYouTubeSignedOut: (() -> Void)?
    @ObservationIgnored private let log = Logger(subsystem: "dev.stow.ios", category: "repository")

    /// While the app is on screen, how often to see whether a check of the channels is due.
    @ObservationIgnored public var checkInterval: Duration = .seconds(60)
    /// While the app is on screen, how often each of YouTube's feeds is read.
    @ObservationIgnored public var feedInterval: (AccountFeed) -> Duration = { .seconds($0.interval) }

    public static let searchResults = 40
    public static let searchKeep = 400
    public static let channelPageVideos = 30
    public static let channelPageStreams = 15
    public static let channelPageFresh: TimeInterval = 30 * 60
    /// Downloads longer than this ask first, with the size.
    public static let longVideoMs = 20 * 60 * 1000

    /// - Parameters:
    ///   - directory: Application Support (a temporary folder in tests).
    ///   - cookieVault: the YouTube sign-in (the Keychain in the app).
    ///   - webSession: for requests to youtube.com (tests pass a stub).
    ///   - titleLookup: asks YouTube for videos' titles in the language picked; nil never asks.
    ///   - macHandover: copies the Mac's channels here when an older version paired this phone.
    public init(youtube: YouTubeTool, demo: Bool = false,
                defaults: UserDefaults = .standard, directory: URL = StowPaths.applicationSupport,
                network: NetworkMonitoring? = nil, cookieVault: CookieVault = KeychainCookieVault(),
                webSession: URLSession? = nil, titleLookup: TitleLooking? = nil, macHandover: MacHandoverSource? = nil) {
        let prefs = Prefs(defaults: defaults)
        let local = LocalStore(directory: directory)
        self.prefs = prefs
        self.local = local
        positions = PositionStore(directory: directory)
        self.directory = directory
        playlistStore = PlaylistStore(directory: directory)
        watchHistory = WatchHistory(directory: directory)
        stats = WatchStats(directory: directory)
        downloads = DownloadManager(local: local, prefs: prefs, network: network ?? PathMonitor(), tool: youtube, directory: directory)
        self.youtube = youtube
        titles = VideoTitles(directory: directory, lookup: titleLookup)
        isDemo = demo
        // The samples never touch your own channels or sign-in.
        standalone = StandaloneEngine(directory: demo ? directory.appending(path: "samples") : directory, youtube: youtube, prefs: prefs,
                                      vault: demo ? InMemoryCookieVault(Data("samples".utf8)) : cookieVault, session: webSession)
        self.macHandover = demo || prefs.macPairing == nil ? nil : macHandover
        if demo { standalone.showSamples(channels: DemoData.channels(), feeds: DemoData.youtubeFeeds()) }
        titles.language = { prefs.titleLanguage }
        titles.videos = { [weak self] in self?.listed ?? [] }
        titles.onChange = { [weak self] in self?.rebuildItems() }
        prefs.onTitleLanguageChange = { [weak self] in self?.rebuildItems() }
        downloads.host = self
        local.onChange = { [weak self] in self?.rebuildItems() }
        positions.onChange = { [weak self] in self?.rebuildItems() }
        watchHistory.onChange = { [weak self] in self?.rebuildItems() }
        standalone.onChange = { [weak self] in self?.applyStandalone() }
        standalone.onExpired = { [weak self] in self?.onYouTubeSignedOut?() }
        standalone.knownVideoIds = { [weak self] in Set(self?.local.videos.keys.map { $0 } ?? []) }
        streams.lookup = { [weak self] video, again in
            guard let self else { throw CancellationError() }
            return try await self.lookUpStream(video, again: again)
        }
        streams.refusedAt = { [youtube] in youtube.streamsRefusedAt }
        applyStandalone()
    }

    /// The engine's state, where the screens read it.
    private func applyStandalone() {
        let newChannels = standalone.repositoryChannels
        if newChannels != channels { channels = newChannels }
        let feeds = standalone.youtubeFeeds
        if feeds != youtubeFeeds { youtubeFeeds = feeds }
        if groups != standalone.groups { groups = standalone.groups }
        rebuildItems()
    }

    /// The app's repository: demo mode from the `-demo` argument or a "demo" file in Application Support.
    public static func live(youtube: YouTubeTool, titleLookup: TitleLooking? = TitleLookup()) -> Repository {
        Repository(youtube: youtube, demo: Demo.isEnabled(), titleLookup: titleLookup,
                   macHandover: FirebaseConfig.load().map { FirestoreHandover(config: $0) })
    }

    /// Once, at launch: picks up the download queue and checks the channels when due.
    public func start() {
        guard !started else { return }
        started = true
        titles.wake()
        downloads.restore()
        if isDemo {
            let sample = DemoData.downloaded()
            if local[sample.id] == nil {
                prefs.addWatchedHere(DemoData.watched)
                queue(sample.id, video: sample)
            }
            return rebuildItems()
        }
        handOverIfNeeded()
        Task { await standalone.checkIfDue(.launch) }
    }

    // Moving from the Mac (once, for phones an older version paired with it; see MacHandover)

    /// Copies what the Mac shared (channels, groups, watched videos) into this phone's own, then
    /// forgets the pairing. In the background: the app works meanwhile. When the Mac's data can't be
    /// reached the pairing stays, and it's tried again at the next launch or when the app comes back.
    /// Downloads, places, history and playlists aren't touched.
    func handOverIfNeeded() {
        guard let source = macHandover, handingOver == nil else { return }
        handingOver = Task {
            defer { handingOver = nil }
            do {
                let mac = try await source.read()
                // Old downloads don't all know what they are.
                let known = Dictionary((mac.sentVideos + mac.channels.flatMap(\.recent)).map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
                for (id, download) in local.videos where download.video == nil {
                    guard let video = known[id] else { continue }
                    local.update(id) { $0.map { var download = $0; download.video = video; return download } }
                }
                prefs.addWatchedHere(mac.watched)
                prefs.signInPromptPending = true
                standalone.adopt(channels: mac.channels, groups: mac.groups)
                log.info("Copied \(mac.channels.count) channels and \(mac.groups.count) groups from the Mac")
            } catch MacHandoverError.refused {
                log.info("The Mac doesn't know this phone any more: nothing to copy")
            } catch {
                log.warning("Couldn't reach what the Mac shared, trying again later: \(String(describing: error), privacy: .public)")
                return
            }
            macHandover = nil
            prefs.clearMacPairing()
            source.forget()
        }
    }

    public func item(_ id: String) -> VideoItem? { items[id] }
    public func channel(_ id: String) -> Channel? { channels.first { $0.id == id } }
    public var playlists: [Playlist] { playlistStore.playlists }

    // Lists the screens show (as the Android app's MainActivity builds them)

    /// Everything but videos only in YouTube's feeds or searches, newest first.
    public var feed: [VideoItem] { Feeds.newestFirst(orderedItems.filter { !$0.onlyInYouTubeFeeds }) }

    /// Everything but search and channel-page results, newest first (Home's channel groups, search's "in your videos").
    public var everything: [VideoItem] { Feeds.newestFirst(orderedItems.filter { !$0.fromSearch }) }

    /// YouTube's Home recommendations, in YouTube's order.
    public var recommended: [VideoItem] { youtubeFeeds.recommended.compactMap { items[$0.id] } }

    /// YouTube's Subscriptions feed with the followed channels' videos slotted in by date.
    public var subscriptionsFeed: [VideoItem] {
        Feeds.subscriptions(feed: youtubeFeeds.subscriptions.compactMap { items[$0.id] }, channelVideos: feed)
    }

    /// Videos downloaded, downloading or waiting, in no particular order.
    public var downloadItems: [VideoItem] {
        orderedItems.filter { $0.state == .queued || $0.state == .downloading || $0.state == .downloaded }
    }

    /// The followed channels first (with their pictures), then the rest YouTube's feeds mention.
    public var knownChannels: [KnownChannel] {
        var seen = Set<String>()
        let followed = channels.map { KnownChannel(id: $0.id, title: $0.title, avatarURL: $0.avatarURL) }
        let fromFeeds = (youtubeFeeds.subscriptions + youtubeFeeds.recommended).filter { !$0.channelId.isEmpty }
            .map { KnownChannel(id: $0.channelId, title: $0.channelTitle, avatarURL: youtubeFeeds.channelAvatars[$0.channelId]) }
        return (followed + fromFeeds).filter { seen.insert($0.id).inserted }
    }

    /// Channels you follow: here, or in YouTube's Subscriptions feed.
    public var subscribedChannels: [KnownChannel] {
        let ids = Set(channels.map(\.id)).union(youtubeFeeds.subscriptions.map(\.channelId))
        return knownChannels.filter { ids.contains($0.id) }
    }

    /// Channel pictures by id: the followed channels' first, then the ones in YouTube's feeds, then
    /// channel pages loaded here.
    public var avatars: [String: String] {
        var result: [String: String] = [:]
        for (id, page) in channelPages { if let url = page.avatarURL { result[id] = url } }
        for (id, url) in youtubeFeeds.channelAvatars { result[id] = url }
        for channel in channels { if let url = channel.avatarURL { result[channel.id] = url } }
        return result
    }

    /// A channel's videos: its latest from YouTube (when loaded here) in YouTube's order, then the
    /// rest you know of, newest first.
    public func channelVideos(_ channelId: String) -> [VideoItem] {
        let known = everything.filter { $0.video.channelId == channelId }
            + orderedItems.filter { $0.fromSearch && $0.video.channelId == channelId }
        let loaded = channelPages[channelId].map { ($0.videoIds + $0.streamIds).compactMap { items[$0] } } ?? []
        let loadedIds = Set(loaded.map(\.id))
        return loaded + known.filter { !loadedIds.contains($0.id) }
    }

    /// The channel's name, from whatever knows it.
    public func channelTitle(_ channelId: String) -> String {
        channel(channelId)?.title ?? knownChannels.first { $0.id == channelId }?.title
            ?? channelPages[channelId]?.title.nilIfEmpty ?? channelVideos(channelId).first?.video.channelTitle
            ?? channelHints[channelId]?.title ?? ""
    }

    /// The name and picture of channels opened from a comment, for their page's header: someone
    /// who never uploaded has an empty channel that names nobody.
    public private(set) var channelHints: [String: (title: String, avatarURL: String?)] = [:]

    public func rememberChannel(_ channelId: String, title: String, avatarURL: String?) {
        channelHints[channelId] = (title, avatarURL)
    }

    public func groupVideos(_ group: ChannelGroup) -> [VideoItem] { Feeds.group(group, all: everything) }

    private var orderedItems: [VideoItem] { itemOrder.compactMap { items[$0] } }

    /// Channels this phone follows, for the Follow buttons.
    public var followedIds: Set<String> { standalone.followedIds }

    /// Stops following a channel; its downloads stay.
    public func unfollow(_ channelId: String) { standalone.unfollow(channelId) }

    // While on screen

    /// The scene became active or left the screen. While it's active, YouTube's Subscriptions is
    /// read every minute and Home every five, each on its own, and the channels are checked when 15
    /// minutes have passed.
    public func setActive(_ active: Bool) {
        loops.forEach { $0.cancel() }
        loops = []
        guard active else {
            stats.flush()
            return
        }
        downloads.reevaluate()
        guard !isDemo else { return }
        if started { handOverIfNeeded() }
        loops = AccountFeed.allCases.map { feed in
            Task { [weak self] in
                while !Task.isCancelled {
                    await self?.standalone.refreshFeed(feed, fresh: feed.fresh)
                    guard let interval = self?.feedInterval(feed) else { return }
                    try? await Task.sleep(for: interval)
                }
            }
        }
        loops.append(Task { [weak self] in
            var trigger = CheckTrigger.foreground
            while !Task.isCancelled {
                await self?.standalone.checkIfDue(trigger)
                trigger = .tick
                guard let interval = self?.checkInterval else { return }
                try? await Task.sleep(for: interval)
            }
        })
    }

    /// For a BGAppRefreshTask: the channels' RSS feeds and a due history sync. True when it worked.
    public func backgroundRefresh() async -> Bool { isDemo ? true : await standalone.backgroundRefresh() }

    func rebuildItems() {
        var merged = Self.mergeItems(channels: channels, local: local.videos, watchedHere: prefs.watchedHere,
                                     feeds: youtubeFeeds, searched: searchedOrder.compactMap { searched[$0] }, saved: positions.positions,
                                     history: watchHistory.entries.map(\.video))
        listed = merged.order.compactMap { merged.items[$0]?.video }
        let language = prefs.titleLanguage
        for video in listed {
            let title = titles.shown(video, in: language)
            if title != video.title { merged.items[video.id]?.video.title = title }
        }
        if merged.items != items { items = merged.items }
        if merged.order != itemOrder { itemOrder = merged.order }
        if started { titles.wake() }
    }

    /// The merge behind `items`, as on Android: YouTube's feeds, then searches, then the followed
    /// channels (each later source wins for a video they share), then downloads and history.
    static func mergeItems(channels: [Channel], local: [String: LocalVideo], watchedHere: Set<String>,
                           feeds: YouTubeFeeds, searched: [Video],
                           saved: [String: SavedPosition] = [:], history: [Video] = []) -> (order: [String], items: [String: VideoItem]) {
        var result: [String: VideoItem] = [:]
        var order: [String] = []
        func put(_ video: Video, onlyInYouTubeFeeds: Bool = true, fromSearch: Bool = false) {
            if result[video.id] == nil { order.append(video.id) }
            result[video.id] = VideoItem(video: video, local: local[video.id], watched: watchedHere.contains(video.id),
                                         onlyInYouTubeFeeds: onlyInYouTubeFeeds, fromSearch: fromSearch)
        }
        for video in feeds.recommended + feeds.subscriptions where result[video.id] == nil { put(video) }
        for video in searched where result[video.id] == nil { put(video, fromSearch: true) }
        // YouTube's feeds know the length of videos the channels' RSS feeds don't, and are read more often.
        func withFeed(_ video: Video) -> Video {
            guard let inFeed = result[video.id]?.video else { return video }
            var video = video
            video.durationSeconds = video.durationSeconds ?? inFeed.durationSeconds
            video.viewCount = Video.newerViews(video.viewCount, inFeed.viewCount)
            return video
        }
        for channel in channels {
            for video in channel.recent { put(withFeed(video), onlyInYouTubeFeeds: false) }
        }
        // Downloads nothing else mentions any more (the search they came from is gone, say) stay
        // listed, so they can still be played and deleted; ones from before downloads knew their
        // video, too.
        for video in local.values.sorted(by: { $0.id < $1.id }) where result[video.id] == nil && video.state != .deleted {
            guard let known = video.video ?? (video.state == .downloaded ? Self.unknownDownload(video.id) : nil) else { continue }
            put(known, fromSearch: true)
        }
        // Videos you're partway through stay listed too, for Continue watching.
        let partway = saved.filter { id, position in
            result[id] == nil && local[id] == nil && position.video != nil && ContinueWatching.isPartway(position)
        }
        for (_, position) in partway.sorted(by: { $0.key < $1.key }) {
            if let known = position.video { put(known, fromSearch: true) }
        }
        // And what you watched, for History (a search it came from may be long gone).
        for video in history where result[video.id] == nil { put(video, fromSearch: true) }
        for (id, item) in result where item.video.isShort && item.local?.state != .downloaded {
            result[id] = nil
        }
        for (id, position) in saved where result[id] != nil && result[id]?.local == nil {
            result[id]?.saved = position
        }
        return (order.filter { result[$0] != nil }, result)
    }

    private static func unknownDownload(_ id: String) -> Video {
        Video(id: id, channelId: "", channelTitle: "", title: tr("Downloaded video"), publishedAt: nil,
              thumbnailURL: "https://i.ytimg.com/vi/\(id)/hqdefault.jpg", isMembersOnly: false)
    }

    /// Pull to refresh: YouTube's Home and Subscriptions, and the channels.
    public func pullToRefresh() async -> RefreshResult {
        guard !isDemo else {
            try? await Task.sleep(for: .milliseconds(800))
            return .done
        }
        return await standalone.refresh()
    }

    // YouTube on the phone

    /// Searches all of YouTube; the results join `items` (so they play and download like any
    /// video). Returns their ids in YouTube's order.
    public func searchYouTube(_ query: String) async throws -> [String] {
        let json = try await youtube.search(query, count: Self.searchResults)
        let videos = try YouTubeListing.parse(json)
        prefs.addRecentSearch(query)
        addFound(videos)
        return videos.map(\.id)
    }

    /// The same with YouTube's search filters (upload date, length, sort): yt-dlp lists YouTube's
    /// results page for them. Without any, a plain search.
    public func searchYouTube(_ query: String, filters: SearchFilters) async throws -> [String] {
        guard !filters.isDefault else { return try await searchYouTube(query) }
        let listing = try await youtube.flatListing(filters.resultsURL(for: query), count: Self.searchResults, cookies: nil)
        let videos = try YouTubeListing.parse(listing.json)
        prefs.addRecentSearch(query)
        addFound(videos)
        return videos.map(\.id)
    }

    /// Loads a channel's latest uploads and past streams from YouTube; they join `items` like
    /// search results. Skipped when loaded in the last half hour.
    public func loadChannelPage(_ channelId: String) async throws {
        if let known = channelPages[channelId], Date.now.timeIntervalSince(known.loadedAt) < Self.channelPageFresh { return }
        let youtube = youtube
        async let uploadsJSON: String? = {
            do {
                return try await youtube.channelTab(channelId: channelId, tab: .videos, count: Self.channelPageVideos)
            } catch {
                // Someone who never uploaded (most people in the comments): an empty channel, as on YouTube.
                if YouTubeListing.hasNoVideosTab(String(describing: error)) { return nil }
                throw error
            }
        }()
        async let streamsJSON = try? youtube.channelTab(channelId: channelId, tab: .streams, count: Self.channelPageStreams)
        let (uploadsText, streamsText) = try await (uploadsJSON, streamsJSON)
        let uploads = try uploadsText.map(YouTubeListing.parse) ?? []
        let streams = (streamsText.flatMap { try? YouTubeListing.parse($0) } ?? []).filter(\.isPastStream)
        addFound(uploads + streams)
        let about = uploadsText ?? streamsText
        channelPages[channelId] = ChannelPage(title: about.flatMap(YouTubeListing.channelTitle) ?? "",
                                              avatarURL: about.flatMap(YouTubeListing.channelAvatar),
                                              videoIds: uploads.map(\.id), streamIds: streams.map(\.id), loadedAt: .now)
    }

    /// Videos from searches and channel pages, for `items`.
    private func addFound(_ videos: [Video]) {
        for video in videos {
            searchedOrder.removeAll { $0 == video.id }
            searchedOrder.append(video.id)
            searched[video.id] = video
        }
        // Keep the latest few lists' videos, not every one since the app started.
        if searchedOrder.count > Self.searchKeep {
            for id in searchedOrder.prefix(searchedOrder.count - Self.searchKeep) { searched[id] = nil }
            searchedOrder.removeFirst(searchedOrder.count - Self.searchKeep)
        }
        rebuildItems()
    }

    /// Where to stream a video that isn't downloaded: kept from a lookup in the last few hours
    /// (or one ahead of the tap), else looked up now. `fresh` looks it up again (the URLs stopped working).
    public func stream(_ video: Video, fresh: Bool = false) async throws -> StreamInfo {
        try await streams.stream(video, fresh: fresh)
    }

    /// Looks up these videos' streams ahead of a tap (the first few still on screen). Not in demo
    /// mode, whose sample videos would be looked up on YouTube for nothing.
    public func prefetchStreams(_ videos: [Video]) {
        guard !isDemo, !videos.isEmpty else { return }
        streams.prefetch(videos)
    }

    /// Looks up the stream of the video that plays next, while one plays (see
    /// `StreamCache.lookAhead`); nil drops it. Not in demo mode, like `prefetchStreams`.
    public func lookAheadStream(_ video: Video?) {
        guard !isDemo else { return }
        streams.lookAhead(video)
    }

    private func lookUpStream(_ video: Video, again: Bool) async throws -> StreamInfo {
        let cookies = video.isMembersOnly ? await cookiesFile() : nil
        defer { if let cookies { try? FileManager.default.removeItem(at: cookies) } }
        return again ? try await youtube.streamAgain(video, cookies: cookies) : try await youtube.stream(video, cookies: cookies)
    }

    /// The downloaded file to play, when there is one.
    public func fileURL(for id: String) -> URL? { local.fileURL(for: id) }

    /// What downloading would take, in bytes (yt-dlp's figure, else an estimate from the length).
    public func downloadSize(_ item: VideoItem) async -> Int64? {
        let cookies = item.video.isMembersOnly ? await cookiesFile() : nil
        defer { if let cookies { try? FileManager.default.removeItem(at: cookies) } }
        if let size = try? await youtube.downloadSize(item.video, cookies: cookies, quality: prefs.downloadQuality) { return size }
        return item.durationMs > 0 ? Feeds.estimatedBytes(durationMs: item.durationMs) : nil
    }

    /// The YouTube cookies (members-only videos) as a temporary cookies.txt (0600); the caller
    /// deletes it. Nil when signed out.
    public func cookiesFile() async -> URL? { isDemo ? nil : standalone.cookiesFile() }

    // Likes

    /// What's known of the account's likes: asked of YouTube once per video while the app runs,
    /// then kept as you change them.
    public private(set) var likes: [String: LikeStatus] = [:]
    /// What each video's page said a like takes (sent along when it's changed).
    @ObservationIgnored private var likePages: [String: VideoLikes.Page] = [:]
    @ObservationIgnored private var likesAsked: Set<String> = []
    @ObservationIgnored private var likesChanging: Set<String> = []

    /// There's an account to like with (demo mode pretends).
    public var canLike: Bool { isDemo || standalone.isSignedIn }

    /// Finds out whether the account likes the video (the watch page asks once the video plays).
    /// Once per video; asked again the next time when it failed. Nothing when signed out.
    public func loadLike(_ videoId: String) {
        guard !isDemo, likesAsked.insert(videoId).inserted else { return }
        Task {
            guard let page = try? await standalone.like(videoId: videoId) else {
                likesAsked.remove(videoId)
                return
            }
            likePages[videoId] = page
            // A like you changed meanwhile is newer than this answer.
            if !likesChanging.contains(videoId) { likes[videoId] = page.status }
        }
    }

    /// Likes the video on YouTube, or takes the like back. It shows at once, and goes back if
    /// YouTube didn't take it. A tap while a change is under way does nothing.
    @discardableResult
    public func setLiked(_ videoId: String, _ liked: Bool) async -> LikeChange {
        guard likesChanging.insert(videoId).inserted else { return .ignored }
        defer { likesChanging.remove(videoId) }
        let before = likes[videoId]
        likes[videoId] = liked ? .liked : .neutral
        do {
            // Demo mode has no account: the button works, nothing is sent.
            if !isDemo { try await standalone.setLiked(videoId: videoId, liked: liked, page: likePages[videoId]) }
            return liked ? .liked : .unliked
        } catch {
            likes[videoId] = before
            if case StandaloneError.auth = error { return .signedOut }
            return .failed
        }
    }

    // Comments

    private var commentsDirectory: URL { directory.appending(path: "comments", directoryHint: .isDirectory) }

    /// The video's top comments: the saved copy unless `fresh` (downloaded videos keep theirs, to
    /// read offline), else fetched with yt-dlp and saved.
    public func comments(_ video: Video, fresh: Bool = false) async throws -> CommentsPage {
        let file = commentsDirectory.appending(path: "\(video.id).json")
        if !fresh, let text = try? String(contentsOf: file, encoding: .utf8), let page = try? Comments.parse(text) { return page }
        let cookies = video.isMembersOnly ? await cookiesFile() : nil
        defer { if let cookies { try? FileManager.default.removeItem(at: cookies) } }
        let trimmed = try Comments.trim(try await youtube.comments(videoId: video.id, cookies: cookies))
        try? FileManager.default.createDirectory(at: commentsDirectory, withIntermediateDirectories: true)
        try? Data(trimmed.utf8).write(to: file, options: .atomic)
        pruneComments()
        return try Comments.parse(trimmed)
    }

    /// Saved comments of videos that aren't downloaded go after a week.
    private func pruneComments() {
        let keep = Set(downloadIds())
        let cutoff = Date.now.addingTimeInterval(-7 * 86_400)
        let files = (try? FileManager.default.contentsOfDirectory(at: commentsDirectory, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        for file in files where !keep.contains(file.deletingPathExtension().lastPathComponent) {
            let modified = (try? file.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            if modified < cutoff { try? FileManager.default.removeItem(at: file) }
        }
    }

    // Actions

    private func queue(_ id: String, video: Video?) {
        // A video streamed before keeps its place once downloaded.
        let streamed = local[id] == nil ? positions[id] : nil
        local.update(id) { existing in
            LocalVideo(id: id, state: .queued, durationMs: existing?.durationMs ?? streamed?.durationMs ?? 0,
                       positionMs: existing?.positionMs ?? streamed?.positionMs ?? 0, sentAt: .now,
                       video: video ?? existing?.video)
        }
        positions.remove(id)
        downloads.enqueue(id, fresh: true)
    }

    /// Downloads any video.
    public func download(_ item: VideoItem) {
        guard !item.isPlayable, !item.isDownloading else { return }
        queue(item.id, video: item.video)
    }

    /// Marks a video (un)watched here, and on YouTube while syncing.
    public func setWatched(_ id: String, _ watched: Bool) {
        let item = item(id)
        if watched, item?.watched == false, let channelId = item?.video.channelId, !channelId.isEmpty {
            stats.addFinished(channelId)
        }
        prefs.setWatchedHere(id, watched)
        if !isDemo { standalone.noteWatched(id, watched) }
        rebuildItems()
    }

    /// Remembers where you are in a video, downloaded or streamed, to pick up from there next time.
    public func savePosition(_ id: String, positionMs: Int, durationMs: Int) {
        guard local[id] != nil else {
            return positions.save(id, positionMs: positionMs, durationMs: durationMs, video: items[id]?.video)
        }
        local.update(id) { existing in
            existing.map { video in
                var video = video
                video.positionMs = positionMs
                if durationMs > 0 { video.durationMs = durationMs }
                return video
            }
        }
    }

    public func retry(_ id: String) {
        queue(id, video: items[id]?.video)
    }

    /// Stops a download under way or deletes the file.
    public func deleteDownload(_ id: String) {
        downloads.cancel(id)
        local.deleteFiles(for: id)
        local.update(id) { existing in
            existing.map { video in
                var video = video
                video.state = .deleted
                video.fileName = nil
                video.sizeBytes = 0
                video.progress = 0
                video.error = nil
                return video
            }
        }
    }

    /// Videos downloaded, downloading or waiting to download.
    public func downloadIds() -> [String] { downloadItems.map(\.id) }

    /// Deletes every download, stops the ones under way, and clears out anything left in the folder.
    public func deleteAllDownloads() {
        downloadIds().forEach(deleteDownload)
        let folder = local.downloadsDirectory
        for name in (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? [] {
            try? FileManager.default.removeItem(at: folder.appending(path: name))
        }
    }

    /// Re-checks waiting downloads under the new network rule.
    public func setWifiOnly(_ on: Bool) {
        prefs.setWifiOnly(on)
        downloads.reevaluate()
    }

    public func storageUsedBytes() -> Int64 { local.storageUsedBytes() }

    /// The same, added up off the main thread (walking a big downloads folder takes a while).
    public func storageUsed() async -> Int64 {
        let folder = local.downloadsDirectory
        return await Task.detached(priority: .utility) { LocalStore.storageUsedBytes(in: folder) }.value
    }

    // Continue watching

    /// Home's shelf: videos you stopped partway through, the latest first.
    public var continueWatching: [VideoItem] { ContinueWatching.shelf(orderedItems) }

    /// "Remove from Continue watching": forgets where you were, so it starts from the beginning.
    public func removeFromContinueWatching(_ id: String) {
        guard local[id] != nil else { return positions.remove(id) }
        local.update(id) { $0.map { var video = $0; video.positionMs = 0; return video } }
    }

    // History

    /// What you watched on this phone, the latest first, with each video's download and place.
    public var history: [VideoItem] { watchHistory.entries.compactMap { items[$0.video.id] } }

    /// Puts the video at the top of History (the player calls it as a new video starts).
    public func recordHistory(_ video: Video) { watchHistory.record(video) }

    public func removeFromHistory(_ id: String) { watchHistory.remove(id) }

    public func clearHistory() { watchHistory.clear() }

    // Clean-up

    /// Settings › "Delete watched downloads after": deletes the watched downloads past it, keeping
    /// them in your lists, except `keeping` (the one playing). Returns how many went.
    @discardableResult
    public func cleanUpWatchedDownloads(keeping: Set<String> = [], now: Date = .now) -> Int {
        let expired = prefs.deleteWatchedAfter.expired(downloadItems, now: now)
            .filter { !keeping.contains($0.id) }
        guard !expired.isEmpty else { return 0 }
        log.info("Deleting \(expired.count) watched downloads")
        expired.forEach { deleteDownload($0.id) }
        return expired.count
    }

    // Channel groups

    public func deleteGroup(_ id: String) { standalone.editGroups { $0.filter { $0.id != id } } }

    @discardableResult
    public func createGroup(_ name: String, with channel: GroupChannel? = nil) -> ChannelGroup {
        createGroupFollowing(name, with: channel).group
    }

    /// Like `createGroup`; also says whether the phone started following the channel.
    public func createGroupFollowing(_ name: String, with channel: GroupChannel? = nil) -> (group: ChannelGroup, followed: Bool) {
        let group = ChannelGroup(id: UUID().uuidString.lowercased(), name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                                 channels: channel.map { [$0] } ?? [])
        let followed = standalone.editGroups { $0 + [group] }
        return (group, !followed.isEmpty)
    }

    public func renameGroup(_ id: String, to name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        standalone.editGroups { groups in groups.map { group in
            guard group.id == id else { return group }
            var group = group
            group.name = name
            return group
        } }
    }

    /// True when that made the phone follow the channel: groups hold followed channels.
    @discardableResult
    public func setInGroup(_ groupId: String, channel: GroupChannel, included: Bool) -> Bool {
        !standalone.editGroups { groups in groups.map { group in
            guard group.id == groupId else { return group }
            var group = group
            group.channels = group.channels.filter { $0.id != channel.id } + (included ? [channel] : [])
            return group
        } }.isEmpty
    }

    /// Moves a group one place up (-1) or down (+1).
    public func moveGroup(_ id: String, by offset: Int) {
        standalone.editGroups { groups in
            guard let from = groups.firstIndex(where: { $0.id == id }), groups.indices.contains(from + offset) else { return groups }
            var groups = groups
            groups.insert(groups.remove(at: from), at: from + offset)
            return groups
        }
    }

    // Playlists

    /// Adding a video that isn't downloaded yet downloads it.
    public func addToPlaylist(_ playlistId: String, _ item: VideoItem) {
        playlistStore.add(playlistId, videoId: item.id)
        download(item)
    }

    @discardableResult
    public func createPlaylist(_ name: String, with item: VideoItem? = nil) -> Playlist {
        let playlist = playlistStore.create(name, firstVideo: item?.id)
        if let item { download(item) }
        return playlist
    }
}

extension Repository: DownloadHost {
    public func videoToDownload(_ id: String) -> Video? { items[id]?.video ?? local[id]?.video }

    /// Members-only downloads say what the sign-in needs.
    public func downloadFailure(_ video: Video, error: Error?) -> String? {
        guard video.isMembersOnly else { return nil }
        switch standalone.accountInfo.state {
        case .signedOut: return tr("Members-only. Sign in to YouTube in Settings.")
        case .expired: return tr("YouTube signed you out. Sign in again in Settings.")
        case .signedIn:
            guard let error, YouTubeFailure.classify(error) == .auth else { return nil }
            standalone.markExpired()
            return tr("YouTube signed you out. Sign in again in Settings.")
        }
    }

    public func downloadFinished(_ video: Video) {
        // Its comments too, to read offline (best effort).
        Task { _ = try? await comments(video, fresh: true) }
    }
}

extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}
