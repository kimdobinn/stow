import Foundation

/// Home's "Continue watching" shelf: videos you stopped partway through, as on YouTube.
public enum ContinueWatching {
    /// At most this many on the shelf.
    public static let limit = 10
    /// Less than this is a peek, not a start.
    public static let minFraction = 0.03
    /// From here on it counts as finished (the end screen, credits), as `SavedPosition` resumes it.
    public static let maxFraction = 0.95

    /// Partway through (between 3 % and 95 %), not marked watched, not live: the most recently
    /// played first, at most `limit`.
    public static func shelf(_ items: [VideoItem], limit: Int = limit) -> [VideoItem] {
        let candidates = items.compactMap { item -> (item: VideoItem, at: Date)? in
            guard !item.watched, item.video.liveStatus != "is_live", let place = place(item) else { return nil }
            let fraction = Double(place.positionMs) / Double(place.durationMs)
            guard fraction >= minFraction, fraction < maxFraction else { return nil }
            return (item, place.at)
        }
        return Array(Feeds.stableSorted(candidates) { $0.at > $1.at }.prefix(limit).map(\.item))
    }

    /// Where you are in it and when that was: the download's own place, else the streamed one.
    /// Nil when there's no place or no known length.
    static func place(_ item: VideoItem) -> (positionMs: Int, durationMs: Int, at: Date)? {
        if let local = item.local {
            let duration = local.durationMs > 0 ? local.durationMs : item.durationMs
            guard local.positionMs > 0, duration > 0 else { return nil }
            return (local.positionMs, duration, local.updatedAt)
        }
        guard let saved = item.saved, saved.positionMs > 0 else { return nil }
        let duration = saved.durationMs > 0 ? saved.durationMs : item.durationMs
        guard duration > 0 else { return nil }
        return (saved.positionMs, duration, saved.updatedAt)
    }

    /// A streamed position worth keeping its video for (so it's on the shelf after a relaunch,
    /// even when no feed or search mentions the video any more).
    static func isPartway(_ saved: SavedPosition) -> Bool {
        guard saved.durationMs > 0 else { return false }
        let fraction = Double(saved.positionMs) / Double(saved.durationMs)
        return fraction >= minFraction && fraction < maxFraction
    }
}
