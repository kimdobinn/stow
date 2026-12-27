import AVFoundation
import Observation
import os
import StowKit
import UIKit

/// Loads the start of the first videos on screen before one is tapped, each into a player of its
/// own (paused, silent, not on screen), so a tap plays what's already here. The tapped video's
/// player becomes the app's (`PlaybackController.play(_:info:from:video:)`).
///
/// It only follows lookups made anyway (`StreamCache`), and never asks YouTube for one. Always on
/// Wi-Fi; on mobile data when Settings says so (`LoadAheadRules`).
@MainActor
final class LoadAhead {
    /// A video ready to play from `start`.
    struct Ready {
        let player: AVPlayer
        let start: Double
    }

    /// How much of a video is asked for, in seconds. The player rounds it up to whole segments of
    /// YouTube's (about 5 s each) and stops there.
    static let seconds: Double = 2
    /// What that comes to for a video, in MB, for Settings: 0.2 at the low quality a first video
    /// starts at, 1.8 to 2.7 once the player knows the connection takes 1080p (measured).
    static let megabytes = "2"

    private let repository: Repository
    /// The video in the player, which has no use for a second one.
    private let playing: @MainActor () -> String?
    private var shown: [String] = []
    private var ready: [String: (info: StreamInfo, video: Ready)] = [:]
    /// Items being made (separate picture and sound have to be put together first).
    private var making: [String: Task<Void, Never>] = [:]
    private var onScreen = true
    /// Waits for links YouTube holds back.
    private var retry: Task<Void, Never>?
    private let log = Logger(subsystem: "dev.stow.ios", category: "streams")

    init(repository: Repository, playing: @escaping @MainActor () -> String?) {
        self.repository = repository
        self.playing = playing
        repository.streams.onFound = { [weak self] _ in self?.update() }
        NotificationCenter.default.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.clear() }
        }
        follow()
    }


    /// The videos ready or on their way.
    var ids: Set<String> { Set(ready.keys).union(making.keys) }
    var readyIds: Set<String> { Set(ready.keys) }

    /// The videos at rest on screen, first first (`StreamPrefetch.pick`). Replaces the ones before.
    func show(_ ids: [String]) {
        shown = ids
        update()
    }

    /// Drops everything, until the next `show`.
    func clear() {
        shown = []
        update()
    }

    /// Off screen nothing is held; back on it, what's shown loads again.
    func setOnScreen(_ on: Bool) {
        guard on != onScreen else { return }
        onScreen = on
        update()
    }

    /// The tapped video, when its start is here and from `info`. The rest is dropped either way.
    func take(_ id: String, info: StreamInfo) -> Ready? {
        let found = ready.removeValue(forKey: id)
        clear()
        guard let found, found.info == info, let item = found.video.player.currentItem, item.status != .failed else {
            found?.video.player.replaceCurrentItem(with: nil)
            return nil
        }
        return found.video
    }

    /// The setting and the network count at once.
    private func follow() {
        withObservationTracking {
            _ = isAllowed
        } onChange: { [weak self] in
            Task { @MainActor in
                self?.update()
                self?.follow()
            }
        }
    }

    private var isAllowed: Bool {
        LoadAheadRules.allowed(on: repository.downloads.networkStatus, onMobile: repository.prefs.loadAheadOnMobile)
    }

    private func update() {
        let wanted = LoadAheadRules.wanted(shown: shown, playing: playing(), allowed: isAllowed && onScreen && !repository.streams.isPaused)
        for (id, each) in ready where !wanted.contains(id) || repository.streams.cached(id) != each.info {
            each.video.player.replaceCurrentItem(with: nil)
            ready[id] = nil
        }
        for (id, task) in making where !wanted.contains(id) {
            task.cancel()
            making[id] = nil
        }
        retry?.cancel()
        var wait: TimeInterval?
        for id in wanted where ready[id] == nil && making[id] == nil {
            guard let info = repository.streams.cached(id) else { continue }
            if let held = info.availableAt?.timeIntervalSinceNow, held > 0 {
                wait = min(wait ?? held, held)
                continue
            }
            make(id, info)
        }
        if let wait {
            retry = Task { [weak self] in
                try? await Task.sleep(for: .seconds(wait + 0.25))
                if !Task.isCancelled { self?.update() }
            }
        }
    }

    private func make(_ id: String, _ info: StreamInfo) {
        let quality = repository.prefs.streamQuality
        // Where a tap would start it.
        let resume = repository.item(id)?.resumeSeconds ?? 0
        let start = resume > 1 ? resume : 0
        making[id] = Task { [weak self] in
            let item = try? await StreamItem.make(info)
            guard let self, !Task.isCancelled else { return }
            making[id] = nil
            guard let item else { return }
            item.preferredMaximumResolution = quality.maximumResolution
            item.audioTimePitchAlgorithm = .timeDomain
            item.preferredForwardBufferDuration = Self.seconds
            let player = AVPlayer()
            player.isMuted = true
            player.replaceCurrentItem(with: item)
            if start > 0 {
                let tolerance = CMTime(seconds: 0.5, preferredTimescale: 600)
                item.seek(to: CMTime(seconds: start, preferredTimescale: 600), toleranceBefore: tolerance, toleranceAfter: tolerance, completionHandler: nil)
            }
            ready[id] = (info, Ready(player: player, start: start))
            log.info("Loading the start of \(id, privacy: .public) ahead of a tap")
        }
    }
}
