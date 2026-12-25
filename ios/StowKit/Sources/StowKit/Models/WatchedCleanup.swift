import Foundation

/// Settings › Downloads › "Delete watched downloads after".
public enum WatchedCleanup: String, CaseIterable, Sendable {
    case never, day, week, month

    public var label: String {
        switch self {
        case .never: tr("Never")
        case .day: tr("1 day")
        case .week: tr("1 week")
        case .month: tr("1 month")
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

    /// Downloads to delete: watched, downloaded, and last played or downloaded longer ago than
    /// this. Their list entries stay, as with "Delete watched downloads".
    public func expired(_ items: [VideoItem], now: Date = .now) -> [VideoItem] {
        guard let interval else { return [] }
        return items.filter { item in
            guard item.watched, item.state == .downloaded, let local = item.local else { return false }
            // `updatedAt` moves with every saved position, so it's when you last watched it (or
            // when it finished downloading, if later).
            return now.timeIntervalSince(local.updatedAt) >= interval
        }
    }
}
