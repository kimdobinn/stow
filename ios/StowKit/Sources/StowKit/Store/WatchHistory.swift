import Foundation
import Observation

/// A video you watched on this phone, and when you last started it.
public struct HistoryEntry: Hashable, Codable, Sendable {
    public var video: Video
    public var watchedAt: Date

    public init(video: Video, watchedAt: Date) {
        self.video = video
        self.watchedAt = watchedAt
    }
}

/// The videos you watched on this phone, the latest first, for the You tab's History. Watching
/// one again moves it to the top. Only the `limit` most recent are kept.
@MainActor
@Observable
public final class WatchHistory {
    public static let limit = 500
    /// The latest first, each video once.
    public private(set) var entries: [HistoryEntry]
    @ObservationIgnored private let file: URL
    /// Called after every change (the Repository rebuilds its items).
    @ObservationIgnored var onChange: (() -> Void)?

    public init(directory: URL) {
        file = directory.appending(path: "history.json")
        entries = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder.stow.decode([HistoryEntry].self, from: $0) } ?? []
    }

    public func record(_ video: Video, at date: Date = .now) {
        entries = Array(([HistoryEntry(video: video, watchedAt: date)] + entries.filter { $0.video.id != video.id }).prefix(Self.limit))
        write()
    }

    public func remove(_ id: String) {
        guard entries.contains(where: { $0.video.id == id }) else { return }
        entries.removeAll { $0.video.id == id }
        write()
    }

    public func clear() {
        guard !entries.isEmpty else { return }
        entries = []
        write()
    }

    private func write() {
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let data = try? JSONEncoder.stow.encode(entries) { try? data.write(to: file, options: .atomic) }
        onChange?()
    }
}
