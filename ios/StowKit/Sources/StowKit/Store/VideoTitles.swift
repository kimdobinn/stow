import Foundation
import os

/// The titles of `TitleLanguage`, for videos whose lists gave another one. The lists stay as they
/// are; `shown` says what to write for a video, and `wake` looks up, a batch at a time in the
/// background, the titles that aren't known yet. Every title is asked for once and kept in
/// titles.json, so switching the language back and forth costs nothing.
@MainActor
final class VideoTitles {
    struct Entry: Codable, Equatable {
        /// Nil: YouTube had none to give (the video is gone or private).
        var title: String?
        /// What the lists called the video when this was looked up, the last few: another one means
        /// the channel renamed it.
        var listed: [String]
        var at: Date
    }

    static let limit = 3000
    static let listedKept = 3
    /// A video that was gone is asked for again after this.
    static let goneAgain: TimeInterval = 7 * 86_400
    /// A renamed one, at the earliest.
    static let renamedAgain: TimeInterval = 3_600
    static let betweenBatches: Duration = .milliseconds(1500)

    private(set) var entries: [TitleLanguage: [String: Entry]]
    private let file: URL
    private let lookup: TitleLooking?
    private let sleep: @Sendable (Duration) async -> Void
    private let now: () -> Date
    private var loop: Task<Void, Never>?
    private let log = Logger(subsystem: "dev.stow.ios", category: "titles")

    /// The language to show, now.
    var language: () -> TitleLanguage = { .english }
    /// The videos to have titles for, as their lists gave them, the most wanted first.
    var videos: () -> [Video] = { [] }
    /// More titles are known (the Repository rebuilds its items).
    var onChange: (() -> Void)?

    /// Without a `lookup` nothing is asked for; what's known is shown.
    init(directory: URL, lookup: TitleLooking?, now: @escaping () -> Date = { .now },
         sleep: @escaping @Sendable (Duration) async -> Void = { try? await Task.sleep(for: $0) }) {
        file = directory.appending(path: "titles.json")
        self.lookup = lookup
        self.sleep = sleep
        self.now = now
        let stored = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder.stow.decode([String: [String: Entry]].self, from: $0) } ?? [:]
        entries = stored.reduce(into: [:]) { result, pair in
            if let language = TitleLanguage(rawValue: pair.key) { result[language] = pair.value }
        }
    }

    /// Already what was asked for, with nothing to look up: an English title is in plain letters.
    nonisolated static func isSettled(_ title: String, _ language: TitleLanguage) -> Bool {
        language == .english && title.unicodeScalars.allSatisfy { $0.isASCII || !$0.properties.isAlphabetic }
    }

    /// The title to write for a video its list called `video.title`.
    func shown(_ video: Video, in language: TitleLanguage) -> String {
        if Self.isSettled(video.title, language) { return video.title }
        return entries[language]?[video.id]?.title ?? video.title
    }

    /// Whether the video's title is still to be looked up.
    func needs(_ video: Video, in language: TitleLanguage) -> Bool {
        // A members-only video can't be in YouTube's unnamed playlists.
        guard !video.isMembersOnly, video.id.count == 11, !Self.isSettled(video.title, language) else { return false }
        guard let known = entries[language]?[video.id] else { return true }
        let age = now().timeIntervalSince(known.at)
        guard let title = known.title else { return age > Self.goneAgain }
        if video.title == title || known.listed.contains(video.title) { return false }
        return age > Self.renamedAgain
    }

    /// The wait after a failure, the `failures`th in a row: no connection (often just at launch) is
    /// tried again soon, then less and less; YouTube saying no waits 15 minutes.
    nonisolated static func afterFailure(_ error: Error, failures: Int) -> Duration {
        let refused = switch error as? StandaloneError {
        case .rateLimited: true
        case .server(let status): status >= 500
        default: false
        }
        return .seconds(refused ? 900 : min(900, 10 << min(max(failures - 1, 0), 7)))
    }

    /// Looks up what's missing, unless that's under way (or waiting after a failure).
    func wake() {
        guard lookup != nil, loop == nil else { return }
        loop = Task { [weak self] in await self?.run() }
    }

    private func run() async {
        defer { loop = nil }
        guard let lookup else { return }
        let size = type(of: lookup).batch
        var failures = 0
        while !Task.isCancelled {
            // Read again for each batch: the list and the language may have changed meanwhile.
            let language = language()
            var batch: [Video] = []
            for video in videos() where batch.count < size && needs(video, in: language) { batch.append(video) }
            guard !batch.isEmpty else { return }
            do {
                let titles = try await lookup.titles(batch.map(\.id), hl: language.hl)
                remember(titles, for: batch, in: language)
                log.info("\(titles.count) of \(batch.count) titles looked up (\(language.rawValue, privacy: .public))")
                failures = 0
                await sleep(Self.betweenBatches)
            } catch {
                log.warning("Couldn't look up titles, trying again later: \(String(describing: error), privacy: .public)")
                failures += 1
                await sleep(Self.afterFailure(error, failures: failures))
            }
        }
    }

    func remember(_ titles: [String: String], for batch: [Video], in language: TitleLanguage) {
        var known = entries[language] ?? [:]
        for video in batch {
            let before = known[video.id]
            let listed = (before?.listed ?? []).filter { $0 != video.title } + [video.title]
            known[video.id] = Entry(title: titles[video.id] ?? before?.title, listed: Array(listed.suffix(Self.listedKept)), at: now())
        }
        if known.count > Self.limit {
            let kept = known.sorted { ($0.value.at, $0.key) > ($1.value.at, $1.key) }.prefix(Self.limit)
            known = Dictionary(uniqueKeysWithValues: kept.map { ($0.key, $0.value) })
        }
        entries[language] = known
        write()
        onChange?()
    }

    private func write() {
        let stored = Dictionary(uniqueKeysWithValues: entries.map { ($0.key.rawValue, $0.value) })
        if let data = try? JSONEncoder.stow.encode(stored) { try? data.write(to: file, options: .atomic) }
    }
}
