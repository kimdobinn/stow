import Foundation

/// When one of YouTube's own feeds (Home or Subscriptions) may be read, and how. Each feed has its
/// own, so trouble with one leaves the other alone. Pure; AppModel does the reading.
struct AccountFeedSchedule: Equatable {
    static func interval(_ feed: AccountFeedKind) -> TimeInterval {
        switch feed {
        case .subscriptions: 60
        // Recommendations aren't in time order: reading them more often only reshuffles them.
        case .home: 5 * 60
        }
    }

    /// yt-dlp reads a feed by itself (when its page can't be read) at most this often: a run is
    /// several requests.
    static let fallbackInterval: TimeInterval = 20 * 60
    static let firstBackoff: TimeInterval = 30 * 60
    static let longestBackoff: TimeInterval = 4 * 3600

    private(set) var loadedAt: Date?
    private(set) var fallbackAt: Date?
    private(set) var backoff: TimeInterval = 0
    private(set) var backoffUntil: Date?

    /// Automatic reads wait after YouTube asked to slow down; asking by hand doesn't.
    func isBackingOff(_ now: Date) -> Bool { backoffUntil.map { now < $0 } ?? false }

    func isFresh(_ feed: AccountFeedKind, _ now: Date) -> Bool {
        loadedAt.map { now.timeIntervalSince($0) < Self.interval(feed) } ?? false
    }

    func isFallbackDue(_ now: Date) -> Bool {
        fallbackAt.map { now.timeIntervalSince($0) >= Self.fallbackInterval } ?? true
    }

    /// The feed was read, either way. Only the page answering ends a backoff.
    mutating func loaded(_ now: Date, page: Bool) {
        loadedAt = now
        guard page else { return }
        backoff = 0
        backoffUntil = nil
    }

    mutating func startedFallback(_ now: Date) { fallbackAt = now }

    /// 30 minutes, doubling up to 4 hours while YouTube keeps answering 429 or 5xx.
    mutating func slowedDown(_ now: Date) {
        backoff = backoff == 0 ? Self.firstBackoff : min(backoff * 2, Self.longestBackoff)
        backoffUntil = now.addingTimeInterval(backoff)
    }
}

/// A fresh read of a feed joined with the one before it.
enum AccountFeedMerge {
    static let limit = 150

    /// `fresh`, then the older entries it doesn't reach: a page is only the feed's top. In
    /// Subscriptions (newest first) those are the ones below the last entry both have, so a video
    /// taken down goes; Home has no order, so all of them.
    static func merge(_ fresh: [FeedVideo], over older: [FeedVideo], _ feed: AccountFeedKind) -> [FeedVideo] {
        let ids = Set(fresh.map(\.id))
        let byId = Dictionary(older.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        var rest = older[...]
        if feed == .subscriptions, let last = older.lastIndex(where: { ids.contains($0.id) }) { rest = older[(last + 1)...] }
        return Array((fresh.map { steadied($0, by: byId[$0.id]) } + rest.filter { !ids.contains($0.id) }).prefix(limit))
    }

    /// Nothing changes between two reads of the same video but its age and its picture's
    /// signature. "3 hours ago" is always rounded down, so the earliest date is the closest.
    private static func steadied(_ video: FeedVideo, by older: FeedVideo?) -> FeedVideo {
        guard let older else { return video }
        var video = video
        video.timestamp = [video.timestamp, older.timestamp].compactMap(\.self).min()
        if video.thumbnailURL?.path() == older.thumbnailURL?.path() { video.thumbnailURL = older.thumbnailURL }
        return video
    }
}
