import Foundation
import Testing
@testable import Stow

@MainActor
struct WatchPlayerTests {
    private let video = Video(id: "abc", channelId: "UC1", channelTitle: "Channel", title: "A video",
                              publishedAt: nil, thumbnailURL: nil, isMembersOnly: false, liveStatus: .unknown)

    @Test func watchingToTheEndMarksItWatchedOnce() async throws {
        let fake = FakeAlarmPlayer()
        fake.script.withLock { $0 = [.started(index: 0, videoId: "abc"),
                                     .videoEnded(videoId: "abc", position: 570, duration: 600),
                                     .videoEnded(videoId: "abc", position: 600, duration: 600),
                                     .exited(.finished)] }
        let player = WatchPlayer(player: fake)
        var outcomes: [WatchPlayer.Outcome] = []
        try await player.play(video, cookiesFile: nil) { outcomes.append($0) }
        for _ in 0..<50 where outcomes.isEmpty { await Task.yield() }
        #expect(outcomes == [.watched(videoId: "abc")])
        #expect(fake.plays.withLock { $0.map(\.ids) } == [["abc"]])
        #expect(fake.plays.withLock { $0.first?.output } == .some(nil))
    }

    @Test func stoppingEarlyIsNotWatched() {
        #expect(WatchPlayer.outcome(of: .videoEnded(videoId: "abc", position: 120, duration: 600)) == nil)
        #expect(WatchPlayer.outcome(of: .videoEnded(videoId: "abc", position: 120, duration: nil)) == nil)
        #expect(WatchPlayer.outcome(of: .loadFailed(videoId: "abc", message: "gone"))
                == .failed(videoId: "abc", message: "gone"))
    }

    @Test func savesWherePlaybackIsAndStartsThere() async throws {
        let fake = FakeAlarmPlayer()
        fake.current.withLock { $0 = NowPlaying(index: 0, count: 1, video: video, isLoading: false, isPaused: false,
                                                position: 61, duration: 600, upNext: nil) }
        let player = WatchPlayer(player: fake)
        player.interval = .milliseconds(10)
        var saved: [(String, TimeInterval, TimeInterval?)] = []
        try await player.play(video, from: 42, cookiesFile: nil, onPosition: { saved.append(($0, $1, $2)) }) { _ in }
        #expect(fake.starts.withLock { $0 } == [42])
        for _ in 0..<200 where saved.isEmpty { try await Task.sleep(for: .milliseconds(5)) }
        #expect(saved.first?.0 == "abc")
        #expect(saved.first?.1 == 61)
        // Paused at the same place: no more saves until it moves.
        let count = saved.count
        try await Task.sleep(for: .milliseconds(60))
        #expect(saved.count == count)
        // Closing saves where it was once more.
        fake.current.withLock { $0?.position = 75 }
        await player.stop()
        #expect(saved.last?.1 == 75)
    }

    @Test func watchedToTheEndStartsOverNextTime() async throws {
        let fake = FakeAlarmPlayer()
        fake.script.withLock { $0 = [.started(index: 0, videoId: "abc"),
                                     .videoEnded(videoId: "abc", position: 590, duration: 600),
                                     .exited(.finished)] }
        let player = WatchPlayer(player: fake)
        var saved: [(String, TimeInterval, TimeInterval?)] = []
        try await player.play(video, cookiesFile: nil, onPosition: { saved.append(($0, $1, $2)) }) { _ in }
        for _ in 0..<50 where saved.isEmpty { await Task.yield() }
        #expect(saved.last?.1 == 600)
        #expect(PlaybackPositions.resume(position: 600, duration: 600) == 0)
    }

    @Test func mpvStartsWhereYouLeftOff() {
        let entry = PlayableVideo(video: video, duration: nil, start: 61.7)
        #expect(MPVCore.loadCommand(for: entry) == ["loadfile", video.watchURL.absoluteString, "append-play", "-1", "start=61"])
        #expect(MPVCore.loadCommand(for: PlayableVideo(video: video, duration: nil)).count == 3)
    }
}

@MainActor
struct PlaybackPositionsTests {
    private func directory() throws -> URL {
        let url = temporaryDirectory()
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    @Test func aPositionSurvivesQuitting() throws {
        let folder = try directory()
        PlaybackPositions(directory: folder).save("abc", position: 61, duration: 600)
        let reopened = PlaybackPositions(directory: folder)
        #expect(reopened.resume(for: "abc") == 61)
        #expect(abs(reopened.fraction(for: "abc") - 61.0 / 600) < 0.0001)
        #expect(reopened.resume(for: "other") == 0)
    }

    @Test func anUnknownLengthKeepsTheOneKnownBefore() throws {
        let positions = PlaybackPositions(directory: try directory())
        positions.save("abc", position: 10, duration: 600)
        positions.save("abc", position: 20, duration: nil)
        #expect(positions.positions["abc"]?.duration == 600)
    }

    @Test func nearTheEndStartsOver() {
        #expect(PlaybackPositions.resume(position: 61, duration: 600) == 61)
        #expect(PlaybackPositions.resume(position: 580, duration: 600) == 0)
        #expect(PlaybackPositions.resume(position: 30, duration: nil) == 30)
    }

    @Test func onlyTheMostRecentAreKept() {
        var many: [String: PlaybackPositions.Saved] = [:]
        for n in 0...PlaybackPositions.limit {
            many["v\(n)"] = .init(position: 1, duration: 2, updatedAt: Date(timeIntervalSince1970: Double(n)))
        }
        let kept = PlaybackPositions.trim(many)
        #expect(kept.count == PlaybackPositions.limit)
        #expect(kept["v0"] == nil)
    }
}
