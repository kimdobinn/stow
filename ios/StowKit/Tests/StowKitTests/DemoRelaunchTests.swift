import Foundation
import Testing
@testable import StowKit

@MainActor
@Suite struct DemoRelaunchTests {
    private func demo(_ youtube: FakeYouTube, _ directory: URL, _ defaults: UserDefaults) -> Repository {
        Repository(youtube: youtube, demo: true, defaults: defaults, directory: directory,
                   network: FixedNetwork(.wifi))
    }

    @Test func aDeletedSampleStaysDeletedAfterARelaunch() async {
        let directory = temporaryDirectory()
        let defaults = freshDefaults()
        let youtube = FakeYouTube()
        let first = demo(youtube, directory, defaults)
        first.start()
        #expect(await eventually { first.item("jNQXAC9IVRw")?.isPlayable == true })
        first.deleteDownload("jNQXAC9IVRw")
        let again = demo(youtube, directory, defaults)
        again.start()
        try? await Task.sleep(for: .milliseconds(200))
        #expect(again.local["jNQXAC9IVRw"]?.state == .deleted)
        #expect(youtube.downloadCalls == ["jNQXAC9IVRw"])
    }

    @Test func aSearchedDownloadIsStillListedAfterARelaunch() async throws {
        let directory = temporaryDirectory()
        let defaults = freshDefaults()
        let youtube = FakeYouTube()
        youtube.searchJSON = #"{"entries":[{"id":"ApTMnGiqY8Y","title":"Charlie bit my finger","channel":"HDCYT","channel_id":"UCHDCYT0000000000000000","duration":75}]}"#
        let first = demo(youtube, directory, defaults)
        first.start()
        _ = try await first.searchYouTube("charlie")
        first.download(try #require(first.item("ApTMnGiqY8Y")))
        #expect(await eventually { first.item("ApTMnGiqY8Y")?.isPlayable == true })
        let again = demo(youtube, directory, defaults)
        again.start()
        #expect(await eventually { again.downloadIds().contains("ApTMnGiqY8Y") })
        #expect(again.item("ApTMnGiqY8Y")?.isPlayable == true)
        #expect(again.item("ApTMnGiqY8Y")?.video.title == "Charlie bit my finger")
        again.deleteDownload("ApTMnGiqY8Y")
        #expect(!again.downloadIds().contains("ApTMnGiqY8Y"))
    }

    /// A download still waiting at relaunch (no search results any more) still downloads.
    @Test func aWaitingRequestStillDownloadsAfterARelaunch() async throws {
        let directory = temporaryDirectory()
        let defaults = freshDefaults()
        let youtube = FakeYouTube()
        youtube.searchJSON = #"{"entries":[{"id":"ApTMnGiqY8Y","title":"Charlie bit my finger","channel":"HDCYT","channel_id":"UCHDCYT0000000000000000","duration":75}]}"#
        let first = Repository(youtube: youtube, demo: true, defaults: defaults, directory: directory,
                               network: FixedNetwork(.offline))
        first.start()
        _ = try await first.searchYouTube("charlie")
        first.download(try #require(first.item("ApTMnGiqY8Y")))
        let again = demo(youtube, directory, defaults)
        again.start()
        #expect(await eventually { again.item("ApTMnGiqY8Y")?.isPlayable == true })
    }
}
