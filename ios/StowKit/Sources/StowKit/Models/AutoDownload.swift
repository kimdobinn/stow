import Foundation

/// Settings › Downloads › "Delete watched downloads after".
public enum WatchedCleanup: String, CaseIterable, Sendable {
    case never, day, week, month

    public var label: String {
        switch self {
        case .never: "Never"
        case .day: "1 day"
        case .week: "1 week"
        case .month: "1 month"
        }
    }

    /// How long a watched download stays; nil: until you delete it.
    public var interval: TimeInterval? {
        switch self {
        case .never: nil
        case .day: 86_400
        case .week: 7 * 86_400
        case .month: 30 * 86_400
        }
    }
}

/// "Download new videos automatically" (per channel) and the clean-up of watched downloads.
public enum AutoDownload {
    /// Only a channel's newest this many count: a phone that was off for weeks doesn't fetch a
    /// whole backlog, and a video you deleted isn't replaced by an older one.
    public static let newestPerChannel = 3

    /// The videos to queue: a channel's newest few uploaded since "Download new videos
    /// automatically" was turned on for it, without Shorts or live or upcoming streams, leaving out
    /// any the phone already has a record of (downloaded, waiting, failed or deleted: those stay
    /// as they are). Newest first.
    /// - Parameters:
    ///   - channels: channel id → when it was turned on.
    ///   - known: videos the phone has a download record of.
    public static func newVideos(_ videos: [Video], channels: [String: Date], known: Set<String>,
                                 perChannel: Int = newestPerChannel) -> [Video] {
        guard !channels.isEmpty else { return [] }
        var seen = Set<String>()
        let eligible = videos.filter { video in
            guard let since = channels[video.channelId], let published = video.publishedAt, published >= since,
                  !video.isShort, !video.isLiveOrUpcoming, video.liveStatus != "post_live" else { return false }
            return seen.insert(video.id).inserted
        }
        var counts: [String: Int] = [:]
        let newest = Feeds.stableSorted(eligible) { ($0.publishedAt ?? .distantPast) > ($1.publishedAt ?? .distantPast) }.filter { video in
            counts[video.channelId, default: 0] += 1
            return counts[video.channelId]! <= perChannel
        }
        return newest.filter { !known.contains($0.id) }
    }

    /// Downloads to delete: watched, downloaded, and last played or downloaded longer ago than
    /// the setting says. Their list entries stay, as with "Delete watched downloads".
    public static func expiredWatched(_ items: [VideoItem], after cleanup: WatchedCleanup, now: Date = .now) -> [VideoItem] {
        guard let interval = cleanup.interval else { return [] }
        return items.filter { item in
            guard item.watched, item.state == .downloaded, let local = item.local else { return false }
            // `updatedAt` moves with every saved position, so it's when you last watched it (or
            // when it finished downloading, if later).
            return now.timeIntervalSince(local.updatedAt) >= interval
        }
    }
}
