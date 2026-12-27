import AVFoundation
import Foundation
import StowKit
import Testing
import UIKit
@testable import Stow

/// The start of videos on screen loaded before a tap, on a demo repository whose "YouTube"
/// streams a small file written here.
@MainActor
@Suite(.serialized) struct LoadAheadTests {
    let repository: Repository
    let controller: PlaybackController
    let network = FixedNetwork(.wifi)
    let directory: URL
    /// Three of the demo's videos (from YouTube's feeds, so not queued for download).
    let first = "dQw4w9WgXcQ"
    let second = "yPYZpwSpKmA"
    let third = "9bZkp7q19f0"

    init() async throws {
        directory = FileManager.default.temporaryDirectory.appending(path: "load-ahead-tests-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var ytdlp = FakeYtDlp()
        ytdlp.streamURL = directory.appending(path: "stream.mp4")
        repository = Repository(youtube: YtDlpTool(ytdlp: ytdlp), demo: true,
                                defaults: UserDefaults(suiteName: "load-ahead-tests-\(UUID().uuidString)")!,
                                directory: directory, network: network)
        repository.start()
        controller = PlaybackController(repository: repository, detailsDirectory: directory.appending(path: "details"))
        try await TestMedia.writeVideo(to: ytdlp.streamURL, seconds: 6)
        for id in [first, second, third] { _ = try await repository.stream(try #require(repository.item(id)).video) }
    }

    private var ahead: LoadAhead { controller.loadAhead }

    private func eventually(_ seconds: Double = 8, _ condition: () -> Bool) async -> Bool {
        let deadline = Date.now.addingTimeInterval(seconds)
        while Date.now < deadline {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(20))
        }
        return condition()
    }

    @Test func aTapPlaysWhatWasLoadedAhead() async throws {
        let before = controller.player
        ahead.show([first, second, third])
        #expect(await eventually { ahead.readyIds == [first, second] })
        // Nothing plays, sounds or shows as playing meanwhile.
        #expect(controller.currentId == nil)
        #expect(controller.player === before)
        controller.play(PlaybackRequest(queue: [first], startId: first))
        // Its player took over at once, with nothing left to look up, and the other one went.
        #expect(controller.player !== before)
        #expect(before.currentItem == nil)
        #expect(!controller.isResolving)
        #expect(controller.isStreaming)
        #expect(!controller.player.isMuted)
        #expect(ahead.ids.isEmpty)
        #expect(await eventually { controller.isPlaying && controller.position > 0.5 })
        #expect(controller.duration > 5)
        // The player's own controls work on the one that took over.
        controller.pause()
        #expect(await eventually { !controller.isPlaying })
        controller.seek(to: 3)
        #expect(await eventually { controller.position > 2.4 })
        controller.stop()
        #expect(controller.player.currentItem == nil)
    }

    @Test func anotherVideoTappedDropsThem() async {
        ahead.show([first, second])
        #expect(await eventually { ahead.readyIds == [first, second] })
        let before = controller.player
        controller.play(PlaybackRequest(queue: [third], startId: third))
        #expect(ahead.ids.isEmpty)
        #expect(controller.player === before)
        #expect(await eventually { controller.isPlaying && controller.position > 0.2 })
        controller.stop()
    }

    @Test func theListMovingOnReplacesThem() async {
        ahead.show([first, second])
        #expect(await eventually { ahead.readyIds == [first, second] })
        ahead.show([second, third])
        #expect(await eventually { ahead.readyIds == [second, third] })
        ahead.show([])
        #expect(ahead.ids.isEmpty)
    }

    @Test func mobileDataNeedsTheSetting() async {
        network.status = .cellular
        ahead.show([first])
        #expect(ahead.ids.isEmpty)
        // Turned on, it counts at once; so does turning it off.
        repository.prefs.loadAheadOnMobile = true
        #expect(await eventually { ahead.readyIds == [first] })
        repository.prefs.loadAheadOnMobile = false
        #expect(await eventually { ahead.ids.isEmpty })
        // Back on Wi-Fi it's loaded whatever the setting; leaving Wi-Fi drops it.
        network.status = .wifi
        #expect(await eventually { ahead.readyIds == [first] })
        network.status = .cellular
        #expect(await eventually { ahead.ids.isEmpty })
    }

    @Test func nothingIsHeldWithTheAppOffScreen() async {
        ahead.show([first])
        #expect(await eventually { ahead.readyIds == [first] })
        ahead.setOnScreen(false)
        #expect(ahead.ids.isEmpty)
        ahead.setOnScreen(true)
        #expect(await eventually { ahead.readyIds == [first] })
        NotificationCenter.default.post(name: UIApplication.didReceiveMemoryWarningNotification, object: nil)
        #expect(await eventually { ahead.ids.isEmpty })
    }

    @Test func aStreamLookedUpAgainIsNotPlayedFromTheOldOne() async throws {
        ahead.show([first])
        #expect(await eventually { ahead.readyIds == [first] })
        repository.streams.forget(first)
        let before = controller.player
        controller.play(PlaybackRequest(queue: [first], startId: first))
        #expect(controller.isResolving)
        #expect(controller.player === before)
        #expect(await eventually { controller.isPlaying && controller.position > 0.2 })
        controller.stop()
    }
}
