import Foundation

/// How big videos are in Home, Subscriptions and search results. Large is the feed as YouTube
/// shows it; the smaller two fit more on a screen.
public enum VideoSize: String, Codable, Sendable, CaseIterable, Identifiable {
    /// One video across: a wide thumbnail with the channel and title below (the default).
    case large
    /// Two across.
    case medium
    /// A list: a small thumbnail with the text beside it.
    case small

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .large: tr("Large")
        case .medium: tr("Medium")
        case .small: tr("Small")
        }
    }

    /// What it looks like, for the picker.
    public var detail: String {
        switch self {
        case .large: tr("One video across, as on YouTube")
        case .medium: tr("Two across")
        case .small: tr("A list with small pictures")
        }
    }

    /// Videos side by side.
    public var columns: Int { self == .medium ? 2 : 1 }

    /// `items` in rows of `columns`, in order; the last row holds what's left.
    public func rows<Item>(_ items: [Item]) -> [[Item]] {
        guard columns > 1 else { return items.map { [$0] } }
        return stride(from: 0, to: items.count, by: columns).map { Array(items[$0..<min($0 + columns, items.count)]) }
    }
}
