import AVFoundation
import Foundation
import StowKit
import Testing
@testable import Stow

/// The queue ("Play next", "Add to queue") and "Listen only", on a demo repository whose
/// "YouTube" streams small files written here.
@MainActor
@Suite(.serialized) struct QueueTests {
    let repository: Repository
    let shell: Shell
    let controller: PlaybackController
    let directory: URL
    /// Two of the demo's videos (from YouTube's feeds, so not queued for download).
    let first = "dQw4w9WgXcQ"
    let second = "yPYZpwSpKmA"

    init() {
        directory = FileManager.default.temporaryDirectory.appending(path: "queue-tests-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let defaults = UserDefaults(suiteName: "queue-tests-\(UUID().uuidString)")!
        // Streams are these files: picture and sound, and the sound alone.
        var ytdlp = FakeYtDlp()
        ytdlp.streamURL = directory.appending(path: "stream.mp4")
        ytdlp.listenURL = directory.appending(path: "sound.m4a")
        repository = Repository(config: nil, youtube: YtDlpTool(ytdlp: ytdlp), demo: true, defaults: defaults,
                                directory: directory, tokenStore: InMemoryTokenStore(), network: FixedNetwork(.offline))
        repository.start()
        shell = Shell(repository: repository)
        controller = PlaybackController(repository: repository, detailsDirectory: directory.appending(path: "details"))
        shell.player = controller
    }

    private func download(_ id: String, seconds: Int = 2) async throws {
        let file = repository.local.downloadsDirectory.appending(path: "\(id).mp4")
        try await TestMedia.writeVideo(to: file, seconds: seconds)
        repository.local.update(id) { _ in
            LocalVideo(id: id, state: .downloaded, progress: 100, fileName: file.lastPathComponent, sizeBytes: 1000, sentAt: .now)
        }
    }

    private func writeStream(seconds: Int) async throws {
        try await TestMedia.writeVideo(to: directory.appending(path: "stream.mp4"), seconds: seconds)
        try await TestMedia.writeAudio(to: directory.appending(path: "sound.m4a"), seconds: seconds)
    }

    private func eventually(_ seconds: Double = 8, _ condition: () -> Bool) async -> Bool {
        let deadline = Date.now.addingTimeInterval(seconds)
        while Date.now < deadline {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(50))
        }
        return condition()
    }

    @Test func aQueuedStreamPlaysAfterADownloadEvenWithoutAutoplay() async throws {
        try await download(first, seconds: 1)
        try await writeStream(seconds: 1)
        #expect(!repository.prefs.autoplay)
        controller.play(PlaybackRequest(queue: [first], startId: first))
        #expect(!controller.hasNext)
        controller.addToQueue(second)
        #expect(controller.queuedUpNext.map(\.id) == [second])
        #expect(controller.laterUpNext.isEmpty)
        #expect(controller.hasNext)
        // The download ends; the queued stream is looked up and plays.
        #expect(await eventually { controller.currentId == second })
        #expect(controller.isStreaming)
        #expect(await eventually { controller.isPlaying && !controller.isResolving })
        // Nothing after it, and Previous goes back through the queue.
        #expect(await eventually { controller.ended })
        #expect(controller.hasPrevious)
        controller.previous()
        #expect(controller.currentId == first)
        controller.stop()
        #expect(controller.queue.isEmpty)
    }

    @Test func playNextGoesBeforeTheRestOfTheList() async throws {
        try await download(first, seconds: 4)
        try await download(second, seconds: 4)
        controller.play(PlaybackRequest(queue: [first, second], startId: first))
        let third = try #require(repository.feed.first { $0.id != first && $0.id != second && !$0.isPlayable }?.id)
        controller.playNext(third)
        #expect(controller.queuedUpNext.map(\.id) == [third])
        #expect(controller.laterUpNext.map(\.id) == [second])
        controller.next()
        #expect(controller.currentId == third)
        // Taken out again: Up next is just the list.
        controller.previous()
        controller.removeFromQueue(third)
        #expect(controller.upNext.map(\.id) == [second])
        controller.stop()
    }

    @Test func queueingWithNothingPlayingStartsInTheMiniPlayer() throws {
        let item = try #require(repository.item(first))
        shell.queue(item, next: false)
        #expect(shell.playback?.startId == first)
        #expect(!shell.playerExpanded)
        #expect(shell.toast != nil)
    }

    @Test func theLookupCarriesTheSoundAlone() async throws {
        // yt-dlp's answer: the best AAC sound on its own beside HLS.
        let json = #"{"id":"abc","hls":"https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1800000000/index.m3u8","best_audio":"https://rr1.googlevideo.com/videoplayback?expire=1800000000&itag=140"}"#
        let stream = try YtDlp.parseStream(Data(json.utf8), videoID: "abc")
        #expect(stream.bestAudioURL?.absoluteString.contains("itag=140") == true)
        // Any way the picture comes, "Listen only" gets it.
        var ytdlp = FakeYtDlp()
        ytdlp.listenURL = URL(string: "https://rr1.googlevideo.com/videoplayback?itag=140")
        let info = try await YtDlpTool(ytdlp: ytdlp).stream(repository.item(first)!.video, cookies: nil)
        #expect(info.listenURL == ytdlp.listenURL)
        #expect(StreamItem.listenOnly(info) != nil)
        #expect(StreamItem.listenOnly(StreamInfo(url: ytdlp.streamURL)) == nil)
    }

    @Test func listenOnlyKeepsThePlaceAndGoesBack() async throws {
        try await writeStream(seconds: 6)
        controller.play(PlaybackRequest(queue: [first], startId: first))
        #expect(controller.isStreaming)
        #expect(await eventually { controller.canListen && controller.position > 1.5 })
        #expect(!controller.isListening)
        let video = try #require(controller.player.currentItem)
        controller.pause()
        let at = controller.position
        controller.setListening(true)
        #expect(controller.isListening)
        // The sound alone, from the same place, still paused; the thumbnail shows.
        #expect(await eventually { controller.player.currentItem !== video && controller.player.currentItem?.status == .readyToPlay })
        #expect(await eventually { abs(controller.position - at) < 0.6 })
        #expect(!controller.isPlaying)
        #expect(!controller.hasFirstFrame)
        let sound = try #require(controller.player.currentItem)
        #expect(try await sound.asset.loadTracks(withMediaType: .video).isEmpty)
        // And back to the picture.
        controller.setListening(false)
        #expect(!controller.isListening)
        #expect(await eventually { controller.player.currentItem !== sound && controller.player.currentItem?.status == .readyToPlay })
        #expect(await eventually { abs(controller.position - at) < 0.6 })
        controller.stop()
        // For this video only: the next play starts with the picture.
        controller.play(PlaybackRequest(queue: [first], startId: first))
        #expect(!controller.isListening)
        controller.stop()
    }

    /// AVFoundation reads YouTube's AAC files as twice their length (and plays silence to that):
    /// listening keeps the video's length, and the video ends there.
    @Test func listeningEndsAtTheVideosLength() async throws {
        try await TestMedia.writeVideo(to: directory.appending(path: "stream.mp4"), seconds: 3)
        try await TestMedia.writeAudio(to: directory.appending(path: "sound.m4a"), seconds: 8)
        controller.play(PlaybackRequest(queue: [first], startId: first))
        #expect(await eventually { controller.canListen && controller.duration > 2 && controller.position > 0.5 })
        let length = controller.duration
        controller.setListening(true)
        #expect(await eventually { controller.player.currentItem?.asset is AVURLAsset && controller.player.currentItem?.status == .readyToPlay })
        #expect(await eventually { controller.ended })
        #expect(abs(controller.duration - length) < 0.01)
        #expect(controller.position <= length + 0.01)
        #expect(controller.player.timeControlStatus == .paused)
        controller.stop()
    }
}
