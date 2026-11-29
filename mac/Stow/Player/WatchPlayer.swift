import Foundation

/// Plays a video picked in Stow (Inbox, channel shelves) in the player window, so watching
/// doesn't need a browser. One video at a time; picking another replaces it, and the alarm
/// replaces it too (`AlarmWindow`).
@MainActor
final class WatchPlayer {
    static let shared = WatchPlayer(player: MPVPlayer(showsControls: true, mode: .watch))

    /// What happened to a video, for the app to act on.
    enum Outcome: Equatable {
        /// Watched to the end (or nearly): mark it watched.
        case watched(videoId: String)
        /// mpv couldn't play it (removed, region-locked, yt-dlp out of date…).
        case failed(videoId: String, message: String)
    }

    private let player: any AlarmPlayer
    private var listening: Task<Void, Never>?
    private var tracking: Task<Void, Never>?
    /// Where the video playing is, for saving it once more when it's replaced or closed.
    private var last: (videoId: String, position: TimeInterval, duration: TimeInterval?)?
    private var onPosition: (@MainActor (String, TimeInterval, TimeInterval?) -> Void)?
    /// How often the position is saved while a video plays.
    var interval: Duration = .seconds(2)

    init(player: any AlarmPlayer) {
        self.player = player
    }

    /// Starts `video` at `start` seconds; `onOutcome` hears when it was watched or failed, and
    /// `onPosition` (video, position, duration) where it is every few seconds and when it's closed,
    /// to pick up from there next time. Throws when mpv can't start.
    func play(_ video: Video, from start: TimeInterval = 0, cookiesFile: URL?,
              onPosition: (@MainActor (String, TimeInterval, TimeInterval?) -> Void)? = nil,
              onOutcome: @escaping @MainActor (Outcome) -> Void) async throws {
        await finishTracking()
        listening?.cancel()
        self.onPosition = onPosition
        let events = try await player.play(playlist: [PlayableVideo(video: video, duration: nil, start: start)],
                                           outputDeviceUID: nil, cookiesFile: cookiesFile)
        listening = Task {
            var reported = false
            for await event in events {
                guard !Task.isCancelled else { continue }
                switch event {
                case .videoEnded(let videoId, let position, let duration):
                    // Watched to the end: next time it starts over.
                    if AlarmPlanner.isWatched(position: position, duration: duration), let duration {
                        last = (videoId, duration, duration)
                    }
                    report()
                case .exited:
                    tracking?.cancel()
                    report()
                default: break
                }
                guard !reported else { continue }
                if let outcome = Self.outcome(of: event) {
                    reported = true
                    onOutcome(outcome)
                }
            }
        }
        tracking = Task { [player, interval] in
            while (try? await Task.sleep(for: interval)) != nil {
                guard let now = await player.nowPlaying(), now.video.id == video.id, !now.isLoading else { continue }
                let changed = last.map { $0.videoId != video.id || $0.position != now.position } ?? true
                last = (video.id, now.position, now.duration)
                if changed { report() }
            }
        }
    }

    func stop() async {
        await finishTracking()
        listening?.cancel()
        await player.stop()
    }

    /// Saves where the video playing is, one last time, before it's replaced or stopped.
    private func finishTracking() async {
        tracking?.cancel()
        tracking = nil
        if let now = await player.nowPlaying(), now.video.id == last?.videoId, !now.isLoading {
            last = (now.video.id, now.position, now.duration)
        }
        report()
        last = nil
    }

    private func report() {
        guard let last else { return }
        onPosition?(last.videoId, last.position, last.duration)
    }

    static func outcome(of event: PlayerEvent) -> Outcome? {
        switch event {
        case .videoEnded(let videoId, let position, let duration):
            AlarmPlanner.isWatched(position: position, duration: duration) ? .watched(videoId: videoId) : nil
        case .loadFailed(let videoId, let message):
            .failed(videoId: videoId, message: message)
        default:
            nil
        }
    }
}
