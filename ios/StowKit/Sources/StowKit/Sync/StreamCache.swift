import CoreGraphics
import Foundation
import os

/// Stream lookups (yt-dlp, a few seconds each), kept in memory until YouTube's URLs expire, so a
/// video looked up ahead of a tap (`prefetch`) or played in the last few hours starts at once.
///
/// One lookup per video at a time: a tap while that video is being prefetched waits for the same
/// lookup. Prefetches run one at a time, at low priority, a few a minute at most, and give way to
/// a tap: they wait while it's looked up, and a tap on another video stops the one running (both
/// would share Python and the connection).
@MainActor
public final class StreamCache {
    /// The flag: the last answer for this video stopped working (`YouTubeTool.streamAgain`).
    public typealias Lookup = @MainActor @Sendable (Video, Bool) async throws -> StreamInfo

    /// Stream URLs count as gone this long before YouTube's expiry, so a video started just
    /// before still has time to load.
    public static let expiryMargin: TimeInterval = 5 * 60
    /// How long a stream is kept when its URLs don't say (YouTube's last about 6 hours).
    public static let defaultLifetime: TimeInterval = 4 * 3600
    /// Prefetches that may start in a minute.
    public static let prefetchesPerMinute = 10
    /// After YouTube refused a stream for asking too much, nothing is looked up ahead for this long.
    public nonisolated static let pauseAfterRefusal: TimeInterval = 10 * 60
    /// Streams kept at most (the oldest go first).
    static let keep = 50

    /// The real lookup; the repository sets it once it's made.
    var lookup: Lookup
    /// When YouTube last refused one (`YouTubeTool.streamsRefusedAt`).
    var refusedAt: @MainActor () -> Date? = { nil }
    /// Told each time a lookup comes in (what loads ahead may be waiting for it).
    public var onFound: (@MainActor (String) -> Void)?
    private let now: @MainActor () -> Date
    private var entries: [String: Entry] = [:]
    private var running: [String: Running] = [:]
    /// Prefetches not started yet, first first.
    private var waiting: [Video] = []
    /// The video to play after the one playing, looked up before `waiting` (see `lookAhead`).
    private var upcoming: Video?
    private var worker: Task<Void, Never>?
    private var prefetchStarts: [Date] = []
    /// Prefetches that failed (members only, removed, …): not tried again ahead of a tap.
    private var failedPrefetches: Set<String> = []
    private let log = Logger(subsystem: "dev.stow.ios", category: "streams")

    public init(now: @escaping @MainActor () -> Date = { .now }, lookup: @escaping Lookup) {
        self.now = now
        self.lookup = lookup
    }

    /// The video's stream: kept from before unless `fresh` (its URLs stopped working), else the
    /// lookup already running for it, else a new one. Prefetches of other videos stop meanwhile.
    public func stream(_ video: Video, fresh: Bool = false) async throws -> StreamInfo {
        let id = video.id
        if fresh {
            entries[id] = nil
        } else if let info = cached(id) {
            log.info("Stream of \(id, privacy: .public) known already")
            return info
        }
        let run = running[id] ?? start(video, prefetch: false, again: fresh)
        let token = UUID()
        run.wanted.insert(token)
        run.isPrefetch = false
        for (other, each) in running where other != id && each.isPrefetch { each.task.cancel() }
        return try await withTaskCancellationHandler {
            try await run.task.value
        } onCancel: {
            // Nobody waits for it any more (another video was picked): it carries on, to be kept,
            // unless a tap on another video needs Python first.
            Task { @MainActor in run.unwant(token) }
        }
    }

    /// Looks these videos up one at a time in the background, unless known already or being
    /// looked up. Replaces the videos still waiting from the call before (the list moved on).
    public func prefetch(_ videos: [Video]) {
        guard !isPaused else { return waiting = [] }
        waiting = videos.filter { cached($0.id) == nil && running[$0.id] == nil && !failedPrefetches.contains($0.id) }
        guard !waiting.isEmpty, worker == nil else { return }
        worker = Task(priority: .utility) { [weak self] in await self?.runPrefetches() }
    }

    /// Looks up the video that plays next (the queue's, or Up next's) in the background, ahead of
    /// the screen's prefetches and with the same limits (a tap's lookup first, a few a minute), so
    /// autoplay and Next start at once. Screen prefetches don't replace it; nil drops it.
    public func lookAhead(_ video: Video?) {
        guard !isPaused else { return upcoming = nil }
        upcoming = video.flatMap { cached($0.id) == nil && running[$0.id] == nil && !failedPrefetches.contains($0.id) ? $0 : nil }
        guard upcoming != nil, worker == nil else { return }
        worker = Task(priority: .utility) { [weak self] in await self?.runPrefetches() }
    }

    /// The kept stream, while its URLs still work.
    public func cached(_ id: String) -> StreamInfo? {
        guard let entry = entries[id] else { return nil }
        guard entry.validUntil > now() else {
            entries[id] = nil
            return nil
        }
        return entry.info
    }

    /// YouTube refused a stream lately: only taps ask.
    public var isPaused: Bool {
        refusedAt().map { now().timeIntervalSince($0) < Self.pauseAfterRefusal } ?? false
    }

    /// Whether a lookup of this video is running (a prefetch or a tap's).
    public func isLookingUp(_ id: String) -> Bool { running[id] != nil }

    public func forget(_ id: String) { entries[id] = nil }

    /// Until when a stream looked up at `lookedUpAt` is used: YouTube's expiry less the margin,
    /// or `defaultLifetime` when the URLs don't carry one.
    public static func validUntil(_ info: StreamInfo, lookedUpAt: Date) -> Date {
        guard let expiry = info.urlsExpireAt else { return lookedUpAt.addingTimeInterval(defaultLifetime) }
        return expiry.addingTimeInterval(-expiryMargin)
    }

    /// How long until another prefetch may start, given when the last ones did (0: now).
    static func prefetchWait(starts: [Date], now: Date) -> TimeInterval {
        let recent = starts.filter { now.timeIntervalSince($0) < 60 }
        guard recent.count >= prefetchesPerMinute, let oldest = recent.min() else { return 0 }
        return 60 - now.timeIntervalSince(oldest)
    }

    // MARK: - Lookups

    private struct Entry {
        var info: StreamInfo
        var validUntil: Date
        var storedAt: Date
    }

    @MainActor private final class Running {
        var task: Task<StreamInfo, any Error>!
        /// Started ahead of a tap, and nobody is waiting for it now.
        var isPrefetch: Bool
        /// The taps waiting for it.
        var wanted: Set<UUID> = []

        init(isPrefetch: Bool) { self.isPrefetch = isPrefetch }

        func unwant(_ token: UUID) {
            wanted.remove(token)
            if wanted.isEmpty { isPrefetch = true }
        }
    }

    private func start(_ video: Video, prefetch: Bool, again: Bool = false) -> Running {
        let id = video.id
        let lookup = lookup
        let run = Running(isPrefetch: prefetch)
        run.task = Task(priority: prefetch ? .utility : nil) { [weak self] in
            do {
                let info = try await lookup(video, again)
                self?.finish(id, run, with: info)
                return info
            } catch {
                self?.finish(id, run, with: nil)
                throw error
            }
        }
        running[id] = run
        return run
    }

    private func finish(_ id: String, _ run: Running, with info: StreamInfo?) {
        if running[id] === run { running[id] = nil }
        guard let info else { return }
        let now = now()
        entries[id] = Entry(info: info, validUntil: Self.validUntil(info, lookedUpAt: now), storedAt: now)
        prune(now)
        onFound?(id)
    }

    private func prune(_ now: Date) {
        entries = entries.filter { $0.value.validUntil > now }
        guard entries.count > Self.keep else { return }
        for (id, _) in entries.sorted(by: { $0.value.storedAt < $1.value.storedAt }).prefix(entries.count - Self.keep) {
            entries[id] = nil
        }
    }

    private func runPrefetches() async {
        defer { worker = nil }
        while upcoming != nil || !waiting.isEmpty {
            if isPaused {
                upcoming = nil
                waiting = []
                return
            }
            // A tap's lookup goes first.
            if running.values.contains(where: { !$0.isPrefetch }) {
                try? await Task.sleep(for: .milliseconds(300))
                continue
            }
            let wait = Self.prefetchWait(starts: prefetchStarts, now: now())
            if wait > 0 {
                try? await Task.sleep(for: .seconds(wait))
                continue
            }
            // The next video to play goes before the ones on screen.
            let video: Video
            if let next = upcoming {
                upcoming = nil
                video = next
            } else {
                video = waiting.removeFirst()
            }
            guard cached(video.id) == nil, running[video.id] == nil else { continue }
            prefetchStarts = (prefetchStarts + [now()]).suffix(Self.prefetchesPerMinute)
            log.info("Looking up the stream of \(video.id, privacy: .public) ahead of a tap")
            let run = start(video, prefetch: true)
            do {
                _ = try await run.task.value
            } catch {
                // Stopped for a tap: not a failure.
                if !run.task.isCancelled, !(error is CancellationError) { failedPrefetches.insert(video.id) }
            }
        }
    }
}

/// Which videos on screen to look up ahead of a tap.
public enum StreamPrefetch {
    /// How long a list stays still before its videos are looked up.
    public static let stillness: Duration = .milliseconds(700)
    /// Videos looked up per still list.
    public static let count = 3

    /// The first `count` videos wholly inside `viewport`, top to bottom, that would stream: not
    /// downloaded, not live or upcoming. `places` are the cards' frames, by video id, in the
    /// viewport's coordinates.
    public static func pick(places: [String: CGRect], viewport: CGRect, count: Int = count,
                            item: (String) -> VideoItem?) -> [Video] {
        guard !viewport.isEmpty else { return [] }
        // A point of slack for rounding.
        let area = viewport.insetBy(dx: -1, dy: -1)
        let shown = places.filter { !$0.value.isEmpty && area.contains($0.value) }
            .sorted { ($0.value.minY, $0.value.minX) < ($1.value.minY, $1.value.minX) }
        return Array(shown.compactMap { item($0.key) }
            .filter { !$0.isPlayable && !$0.video.isLiveOrUpcoming }
            .prefix(count)
            .map(\.video))
    }
}
