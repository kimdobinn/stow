import os
import StowKit
import SwiftUI

extension View {
    /// On a feed's scroll view: once it has been still for a moment, the streams of the first
    /// videos wholly on screen are looked up (`Repository.prefetchStreams`) and the start of the
    /// first ones loaded (`LoadAhead`), so a tap on one plays at once instead of waiting for
    /// yt-dlp. The feed's cards say where they are (`prefetchPlace`).
    func prefetchesStreams() -> some View { modifier(PrefetchingFeed()) }

    /// On a video card or row: where it is, for its feed's prefetching (nothing outside a feed).
    func prefetchPlace(_ id: String) -> some View { modifier(PrefetchPlace(id: id)) }
}

/// A feed's visible area, where its cards are, and when anything last moved. Not observable:
/// cards report on every frame of a scroll, and that mustn't redraw anything.
@MainActor
final class FeedPrefetch {
    private weak var repository: Repository?
    private weak var loadAhead: LoadAhead?
    private var viewport: CGRect = .zero
    private var places: [String: CGRect] = [:]
    private var lastMove = ContinuousClock.now
    private var waiting: Task<Void, Never>?
    private var shown = false
    /// The watch page is up over the feed.
    private var covered = false
    private let log = Logger(subsystem: "dev.stow.ios", category: "streams")

    func show(_ repository: Repository, loadAhead: LoadAhead?) {
        self.repository = repository
        self.loadAhead = loadAhead
        shown = true
        moved()
    }

    func hide() {
        shown = false
        waiting?.cancel()
        waiting = nil
        loadAhead?.show([])
    }

    /// With the watch page up nothing loads ahead; when it goes down, what's on screen does again
    /// (playing a video dropped it).
    func setCovered(_ on: Bool) {
        guard on != covered else { return }
        covered = on
        if !on, shown, waiting == nil { loadAhead?.show(onScreen().map(\.id)) }
    }

    private func onScreen() -> [Video] {
        guard let repository else { return [] }
        return StreamPrefetch.pick(places: places, viewport: viewport) { repository.item($0) }
    }

    func setViewport(_ frame: CGRect) {
        viewport = frame
        moved()
    }

    func place(_ id: String, _ frame: CGRect) {
        places[id] = frame
        moved()
    }

    func remove(_ id: String) { places[id] = nil }

    /// Waits until nothing has moved for `StreamPrefetch.stillness` (a move meanwhile pushes it back).
    private func moved() {
        lastMove = .now
        guard shown, waiting == nil else { return }
        waiting = Task { [weak self] in
            while true {
                guard let self, !Task.isCancelled else { return }
                let still = ContinuousClock.now - lastMove
                if still >= StreamPrefetch.stillness { break }
                try? await Task.sleep(for: StreamPrefetch.stillness - still)
            }
            guard let self, !Task.isCancelled else { return }
            waiting = nil
            prefetch()
        }
    }

    private func prefetch() {
        guard let repository else { return }
        let videos = onScreen()
        log.debug("Still on \(videos.map(\.id).joined(separator: ", "), privacy: .public)")
        repository.prefetchStreams(videos)
        if !covered { loadAhead?.show(videos.map(\.id)) }
    }
}

private struct PrefetchingFeed: ViewModifier {
    @Environment(Repository.self) private var repository
    @Environment(PlaybackController.self) private var controller: PlaybackController?
    @Environment(Shell.self) private var shell: Shell?
    @State private var feed = FeedPrefetch()

    func body(content: Content) -> some View {
        content
            .environment(\.feedPrefetch, feed)
            // What's on screen: the scroll view's frame, which already stops at the bars (its
            // content scrolls on under them).
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { feed.setViewport($0) }
            .onAppear { feed.show(repository, loadAhead: controller?.loadAhead) }
            .onChange(of: shell?.playerExpanded, initial: true) { _, expanded in feed.setCovered(expanded == true) }
            // Another tab or a pushed page: nothing of this feed is on screen.
            .onDisappear { feed.hide() }
    }
}

private struct PrefetchPlace: ViewModifier {
    let id: String
    @Environment(\.feedPrefetch) private var feed

    func body(content: Content) -> some View {
        if let feed {
            content
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { feed.place(id, $0) }
                .onDisappear { feed.remove(id) }
        } else {
            content
        }
    }
}

nonisolated private struct FeedPrefetchKey: EnvironmentKey {
    static let defaultValue: FeedPrefetch? = nil
}

extension EnvironmentValues {
    /// The feed whose streams are looked up ahead of a tap (set by `prefetchesStreams`).
    nonisolated var feedPrefetch: FeedPrefetch? {
        get { self[FeedPrefetchKey.self] }
        set { self[FeedPrefetchKey.self] = newValue }
    }
}
