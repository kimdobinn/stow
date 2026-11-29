import Foundation
import Observation

/// Where you left off in videos watched in Stow's player, so playing one again picks up from
/// there (and its thumbnail shows how far you got). Saved as positions.json next to state.json;
/// only the `limit` most recent are kept.
@MainActor
@Observable
final class PlaybackPositions {
    struct Saved: Codable, Equatable {
        var position: TimeInterval
        var duration: TimeInterval?
        var updatedAt: Date
    }

    static let limit = 500
    private(set) var positions: [String: Saved]
    @ObservationIgnored private let file: URL

    init(directory: URL) {
        file = directory.appending(path: "positions.json")
        positions = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode([String: Saved].self, from: $0) } ?? [:]
    }

    /// Where to start `videoId`, in seconds: where you left off, or the start when that was the end.
    func resume(for videoId: String) -> TimeInterval {
        positions[videoId].map { Self.resume(position: $0.position, duration: $0.duration) } ?? 0
    }

    /// How far you got, 0…1 (0 when not started or the length isn't known).
    func fraction(for videoId: String) -> Double {
        guard let saved = positions[videoId], let duration = saved.duration, duration > 0 else { return 0 }
        return min(max(saved.position / duration, 0), 1)
    }

    func save(_ videoId: String, position: TimeInterval, duration: TimeInterval?) {
        let duration = duration.flatMap { $0 > 0 ? $0 : nil } ?? positions[videoId]?.duration
        positions[videoId] = Saved(position: max(0, position), duration: duration, updatedAt: .now)
        positions = Self.trim(positions)
        if let data = try? JSONEncoder().encode(positions) { try? data.write(to: file, options: .atomic) }
    }

    /// Within the last 5 % (the end screen, credits) counts as finished: it starts over.
    static func resume(position: TimeInterval, duration: TimeInterval?) -> TimeInterval {
        guard position > 0 else { return 0 }
        if let duration, duration > 0, position >= duration * 0.95 { return 0 }
        return position
    }

    static func trim(_ positions: [String: Saved]) -> [String: Saved] {
        guard positions.count > limit else { return positions }
        return Dictionary(uniqueKeysWithValues: positions.sorted { $0.value.updatedAt > $1.value.updatedAt }.prefix(limit).map { ($0.key, $0.value) })
    }
}
