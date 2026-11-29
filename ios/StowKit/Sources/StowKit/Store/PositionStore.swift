import Foundation

/// Where you left off in a video, and how long it is (0 when not known yet).
public struct SavedPosition: Hashable, Codable, Sendable {
    public var positionMs: Int
    public var durationMs: Int
    public var updatedAt: Date
    /// What the video is, for Continue watching after a relaunch (nil in files from before it).
    public var video: Video?

    public init(positionMs: Int, durationMs: Int, updatedAt: Date = .now, video: Video? = nil) {
        self.positionMs = positionMs
        self.durationMs = durationMs
        self.updatedAt = updatedAt
        self.video = video
    }

    /// Where to start, in seconds: where you left off, or the start when that was the end (or nearly).
    public var resumeSeconds: Double { Self.resumeSeconds(positionMs: positionMs, durationMs: durationMs) }

    /// Within the last 5 % (the end screen, credits) counts as finished: it starts over.
    public static func resumeSeconds(positionMs: Int, durationMs: Int) -> Double {
        guard positionMs > 0 else { return 0 }
        if durationMs > 0, Double(positionMs) >= Double(durationMs) * 0.95 { return 0 }
        return Double(positionMs) / 1000
    }
}

/// Where you left off in videos that were streamed, not downloaded (a download keeps its own, in
/// `LocalStore`). Only the `limit` most recent are kept.
@MainActor
public final class PositionStore {
    public static let limit = 500
    public private(set) var positions: [String: SavedPosition]
    private let file: URL
    /// Called after every change (the Repository rebuilds its items).
    var onChange: (() -> Void)?

    public init(directory: URL) {
        file = directory.appending(path: "positions.json")
        positions = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder.stow.decode([String: SavedPosition].self, from: $0) } ?? [:]
    }

    public subscript(_ id: String) -> SavedPosition? { positions[id] }

    public func save(_ id: String, positionMs: Int, durationMs: Int, video: Video? = nil) {
        let known = positions[id]
        positions[id] = SavedPosition(positionMs: max(0, positionMs), durationMs: durationMs > 0 ? durationMs : known?.durationMs ?? 0,
                                      video: video ?? known?.video)
        positions = Self.trim(positions)
        write()
    }

    public func remove(_ id: String) {
        guard positions[id] != nil else { return }
        positions[id] = nil
        write()
    }

    static func trim(_ positions: [String: SavedPosition]) -> [String: SavedPosition] {
        guard positions.count > limit else { return positions }
        return Dictionary(uniqueKeysWithValues: positions.sorted { $0.value.updatedAt > $1.value.updatedAt }.prefix(limit).map { ($0.key, $0.value) })
    }

    private func write() {
        if let data = try? JSONEncoder.stow.encode(positions) { try? data.write(to: file, options: .atomic) }
        onChange?()
    }
}
