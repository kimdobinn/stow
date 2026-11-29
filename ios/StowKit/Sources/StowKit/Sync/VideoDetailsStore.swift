import Foundation
import os

/// The watch page's details of each video (description, counts, chapters, storyboard), kept in
/// memory and on disk so a downloaded video still has its description offline.
///
/// A streamed video's details come with its stream lookup (`remember`); a downloaded one's are
/// looked up when its watch page opens (`details`, yt-dlp's `-j`), once per video at a time.
/// Saved copies of videos that aren't downloaded go after two weeks (`prune`).
@MainActor
public final class VideoDetailsStore {
    /// yt-dlp's `-j` answer for the video.
    public typealias Fetch = @MainActor @Sendable (Video) async throws -> String

    /// Saved details of videos that aren't downloaded are kept this long.
    public static let keepFor: TimeInterval = 14 * 86_400
    /// Videos kept in memory at most (the oldest go first).
    static let memoryLimit = 60

    private let directory: URL
    private let fetch: Fetch
    private var memory: [String: VideoDetails] = [:]
    private var memoryOrder: [String] = []
    private var running: [String: Task<VideoDetails, any Error>] = [:]
    private let log = Logger(subsystem: "dev.stow.ios", category: "details")

    public init(directory: URL, fetch: @escaping Fetch) {
        self.directory = directory
        self.fetch = fetch
    }

    /// Known already: from this run, else saved before.
    public func cached(_ id: String) -> VideoDetails? {
        if let details = memory[id] { return details }
        guard let data = try? Data(contentsOf: file(id)), let details = try? JSONDecoder().decode(VideoDetails.self, from: data) else {
            return nil
        }
        keep(details, for: id)
        return details
    }

    /// The video's details: known already, else looked up (one lookup per video at a time) and saved.
    public func details(_ video: Video) async throws -> VideoDetails {
        if let details = cached(video.id) { return details }
        let id = video.id
        let task = running[id] ?? {
            let fetch = fetch
            let task = Task {
                let json = try await fetch(video)
                // A full answer is a few hundred KB (every format): read off the main thread.
                return try await Task.detached(priority: .utility) { try VideoDetails.parse(json: json) }.value
            }
            running[id] = task
            return task
        }()
        defer { if running[id] == task { running[id] = nil } }
        let details = try await task.value
        remember(details, for: id)
        return details
    }

    /// Keeps details that came another way (with a stream lookup), replacing older ones.
    public func remember(_ details: VideoDetails, for id: String) {
        guard !details.isEmpty else { return }
        let known = memory[id]
        keep(details, for: id)
        guard known != details else { return }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try JSONEncoder().encode(details).write(to: file(id), options: .atomic)
        } catch {
            log.warning("Couldn't save the details of \(id, privacy: .public): \(error.localizedDescription, privacy: .public)")
        }
    }

    /// Deletes saved details older than `keepFor`, except those of `keeping` (downloaded videos).
    public func prune(keeping: Set<String>, now: Date = .now) {
        let cutoff = now.addingTimeInterval(-Self.keepFor)
        let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        for file in files where !keeping.contains(file.deletingPathExtension().lastPathComponent) {
            let modified = (try? file.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            if modified < cutoff { try? FileManager.default.removeItem(at: file) }
        }
    }

    private func keep(_ details: VideoDetails, for id: String) {
        memory[id] = details
        memoryOrder.removeAll { $0 == id }
        memoryOrder.append(id)
        if memoryOrder.count > Self.memoryLimit {
            for old in memoryOrder.prefix(memoryOrder.count - Self.memoryLimit) { memory[old] = nil }
            memoryOrder.removeFirst(memoryOrder.count - Self.memoryLimit)
        }
    }

    private func file(_ id: String) -> URL {
        directory.appending(path: "\(id).json")
    }
}
