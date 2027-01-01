import Foundation
import StowKit
import SwiftUI
import Testing
@testable import Stow

/// The watch page's details: what the stream lookup passes along, the line under the title, the
/// description's links and timestamps, and the player looking them up beside a download.
@MainActor
@Suite(.serialized) struct WatchDetailsTests {
    let repository: Repository
    let controller: PlaybackController
    let detailsDirectory: URL
    let video = "dQw4w9WgXcQ"

    init() {
        let directory = FileManager.default.temporaryDirectory.appending(path: "details-tests-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let defaults = UserDefaults(suiteName: "details-tests-\(UUID().uuidString)")!
        repository = Repository(youtube: YtDlpTool(ytdlp: FakeYtDlp()), demo: true, defaults: defaults,
                                directory: directory, network: FixedNetwork(.offline))
        repository.start()
        detailsDirectory = directory.appending(path: "details")
        controller = PlaybackController(repository: repository, detailsDirectory: detailsDirectory)
    }

    @Test func theStreamLookupBringsTheDetails() throws {
        let json = #"""
        {"id":"abc","hls":"https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1764300000/ei/x/file/index.m3u8",
         "video":null,"audio":null,"progressive":null,"headers":{},"duration":120,"is_live":false,
         "details":{"description":"Intro 0:00","view_count":1500000,"like_count":20000,"upload_date":"20240101","duration":120,
                    "chapters":[{"start_time":0,"end_time":60,"title":"Intro"},{"start_time":60,"end_time":120,"title":"Rest"}],
                    "formats":[{"format_id":"sb0","format_note":"storyboard","protocol":"mhtml","width":160,"height":90,
                                "rows":10,"columns":10,"fps":1,"fragments":[{"url":"https://i.ytimg.com/sb/abc/M0.jpg","duration":100},
                                                                             {"url":"https://i.ytimg.com/sb/abc/M1.jpg","duration":20}]}]}}
        """#
        let stream = try YtDlp.parseStream(Data(json.utf8), videoID: "abc")
        let details = try #require(stream.details)
        #expect(details.viewCount == 1_500_000)
        #expect(details.chapters.map(\.title) == ["Intro", "Rest"])
        #expect(details.storyboard?.sheets.count == 2)
    }

    @Test func aStreamWithoutDetailsStillPlays() throws {
        let json = #"{"id":"abc","hls":"https://example.invalid/a.m3u8","headers":{},"is_live":false}"#
        #expect(try YtDlp.parseStream(Data(json.utf8), videoID: "abc").details == nil)
    }

    @Test func theLineUnderTheTitle() throws {
        let item = try #require(repository.item(video))
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let details = VideoDetails(viewCount: 1_234_567, uploadedAt: now.addingTimeInterval(-3 * 365 * 86_400))
        #expect(WatchLine.line(item, details: details, length: 0, now: now).hasPrefix("1.2M views · 3 years ago"))
        #expect(WatchLine.line(item, details: details, length: 83_000, now: now).contains("1:23"))
        // Without details: the listing's views and date.
        #expect(WatchLine.line(item, details: nil, length: 0, now: now) == Format.views(try #require(item.video.viewCount)) + " · " + Format.whenText(item, now: now)
                + (item.video.isMembersOnly ? " · Members only" : ""))
    }

    @Test func descriptionLinksAndTimestamps() throws {
        let text = DescriptionCard.linked("See 1:23 and https://example.com")
        let links = text.runs.compactMap(\.link)
        #expect(links.count == 2)
        #expect(DescriptionCard.seekSeconds(links[0]) == 83)
        #expect(links[1] == URL(string: "https://example.com"))
        #expect(DescriptionCard.seekSeconds(links[1]) == nil)
        #expect(String(text.characters) == "See 1:23 and https://example.com")
    }

    @Test func aDownloadLooksItsDetailsUpBesidePlaying() async throws {
        let file = repository.local.downloadsDirectory.appending(path: "\(video).mp4")
        try await TestMedia.writeVideo(to: file, seconds: 2)
        repository.local.update(video) { _ in
            LocalVideo(id: video, state: .downloaded, progress: 100, fileName: file.lastPathComponent, sizeBytes: 1000, sentAt: .now)
        }
        controller.play(PlaybackRequest(queue: [video], startId: video))
        // Playing doesn't wait for them.
        #expect(controller.fileURL != nil)
        #expect(await eventually { controller.details != nil })
        #expect(controller.details?.description == "A short film by the Blender Institute.")
        // Kept for next time (offline).
        #expect(FileManager.default.fileExists(atPath: detailsDirectory.appending(path: "\(video).json").path))
        controller.stop()
        #expect(controller.details == nil)
        #expect(!controller.hasFirstFrame)
    }

    private func eventually(_ seconds: Double = 8, _ condition: () -> Bool) async -> Bool {
        let deadline = Date.now.addingTimeInterval(seconds)
        while Date.now < deadline {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(50))
        }
        return condition()
    }
}
