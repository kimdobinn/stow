import CoreGraphics
import Foundation
import Testing
@testable import StowKit

@Suite struct VideoDetailsTests {
    private let json = """
    {"id": "abc", "duration": 213, "description": "  Hello\\n0:00 Intro\\n1:30 Main  ",
     "view_count": 1234567, "like_count": 45678, "upload_date": "20210303", "timestamp": null,
     "chapters": [{"start_time": 90, "end_time": 213, "title": " Main "},
                  {"start_time": 0, "end_time": 90, "title": "Intro"}],
     "formats": [
      {"format_id": "sb1", "format_note": "storyboard", "width": 160, "height": 90, "rows": 5, "columns": 5,
       "fps": 0.507, "fragments": [{"url": "https://i.ytimg.com/sb/abc/L2/M0.jpg", "duration": 49.3}]},
      {"format_id": "sb0", "format_note": "storyboard", "width": 320, "height": 180, "rows": 3, "columns": 3,
       "fps": 0.5070422535211268, "fragments": [
         {"url": "https://i.ytimg.com/sb/abc/L3/M0.jpg?sigh=rs$A", "duration": 17.75},
         {"url": "https://i.ytimg.com/sb/abc/L3/M1.jpg?sigh=rs$A", "duration": 17.75}]},
      {"format_id": "18", "format_note": "360p", "width": 640, "height": 360}
    ]}
    """

    @Test func readsYtDlpsAnswer() throws {
        let details = try VideoDetails.parse(json: json)
        #expect(details.description == "Hello\n0:00 Intro\n1:30 Main")
        #expect(details.viewCount == 1_234_567)
        #expect(details.likeCount == 45_678)
        #expect(details.uploadedAt == Date(timeIntervalSince1970: 1_614_729_600))
        #expect(details.chapters == [Chapter(start: 0, end: 90, title: "Intro"), Chapter(start: 90, end: 213, title: "Main")])
        #expect(details.storyboard?.frameWidth == 320)
        #expect(details.storyboard?.sheets.count == 2)
        #expect(!details.isEmpty)
    }

    @Test func theExactTimeWinsOverTheDay() throws {
        let details = try VideoDetails.parse(json: #"{"timestamp": 1614770000, "upload_date": "20210303"}"#)
        #expect(details.uploadedAt == Date(timeIntervalSince1970: 1_614_770_000))
        #expect(details.chapters.isEmpty)
        #expect(details.storyboard == nil)
    }

    @Test func nothingIsEmpty() throws {
        #expect(try VideoDetails.parse(json: "{}").isEmpty)
        #expect(throws: (any Error).self) { try VideoDetails.parse(json: "not json") }
    }

    @Test func keepsDetailsThroughCodable() throws {
        let details = try VideoDetails.parse(json: json)
        let again = try JSONDecoder().decode(VideoDetails.self, from: JSONEncoder().encode(details))
        #expect(again == details)
    }

    // MARK: Chapters

    @Test func chaptersEndWhereTheNextStarts() {
        let chapters = Chapter.parse([
            JSONObject(["start_time": 0, "title": "A"]),
            JSONObject(["start_time": 60, "title": "B"]),
            JSONObject(["start_time": 30, "end_time": 40, "title": "C"]),
        ], duration: 100)
        #expect(chapters.map(\.title) == ["A", "C", "B"])
        #expect(chapters.map(\.end) == [30, 60, 100])
    }

    @Test func oneChapterIsNone() {
        #expect(Chapter.parse([JSONObject(["start_time": 0, "end_time": 100, "title": "All"])], duration: 100).isEmpty)
        #expect(Chapter.parse([JSONObject(["title": "No start"]), JSONObject(["start_time": 5, "title": "X"])], duration: 100).isEmpty)
    }

    @Test func findsTheChapterPlaying() {
        let chapters = [Chapter(start: 0, end: 30, title: "A"), Chapter(start: 30, end: 60, title: "B"), Chapter(start: 60, end: 90, title: "C")]
        #expect(Chapter.index(in: chapters, at: 0) == 0)
        #expect(Chapter.index(in: chapters, at: 29.9) == 0)
        #expect(Chapter.index(in: chapters, at: 30) == 1)
        #expect(Chapter.index(in: chapters, at: 500) == 2)
        #expect(Chapter.index(in: [], at: 10) == nil)
        // Before the first chapter (one starting late): the first.
        #expect(Chapter.index(in: [Chapter(start: 5, end: 10, title: "X"), Chapter(start: 10, end: 20, title: "Y")], at: 1) == 0)
        #expect(VideoDetails(chapters: chapters).chapter(at: 45)?.title == "B")
    }

    @Test func segmentsAlongTheBar() {
        let chapters = [Chapter(start: 0, end: 25, title: "A"), Chapter(start: 25, end: 75, title: "B"), Chapter(start: 75, end: 100, title: "C")]
        #expect(Chapter.segments(chapters, duration: 100) == [0...0.25, 0.25...0.75, 0.75...1])
        // The player's length runs a little short: the last chapter's start still fits.
        #expect(Chapter.segments(chapters, duration: 80).last == 0.9375...1)
        #expect(Chapter.segments(chapters, duration: 0).isEmpty)
        #expect(Chapter.segments(Array(chapters.prefix(1)), duration: 100).isEmpty)
    }

    @Test func gapsBetweenChaptersOnly() {
        let spans = Chapter.spans([0...0.25, 0.25...0.75, 0.75...1], width: 200, gap: 2)
        #expect(spans == [0...49, 51...149, 151...200])
        // A chapter narrower than its gaps isn't drawn.
        #expect(Chapter.spans([0...0.5, 0.5...0.501, 0.501...1], width: 200, gap: 2).count == 2)
    }

    // MARK: Storyboards

    @Test func findsTheFrameForATime() throws {
        let board = try #require(try VideoDetails.parse(json: json).storyboard)
        #expect(board.framesPerSheet == 9)
        #expect(abs(board.interval - 1.9722) < 0.001)
        #expect(board.frame(at: 0) == .init(sheet: board.sheets[0], rect: CGRect(x: 0, y: 0, width: 320, height: 180)))
        // Frame 4: the middle of the first sheet.
        #expect(board.frame(at: 4 * board.interval + 0.1)?.rect == CGRect(x: 320, y: 180, width: 320, height: 180))
        // Frame 10: the second sheet, second cell.
        let frame = try #require(board.frame(at: 10 * board.interval + 0.1))
        #expect(frame.sheet == board.sheets[1])
        #expect(frame.rect.origin == CGPoint(x: 320, y: 0))
        // Past the end: the last frame; before the start, or not a number: the first.
        #expect(board.frame(at: 10_000)?.sheet == board.sheets[1])
        #expect(board.frame(at: .infinity)?.sheet == board.sheets[1])
        #expect(board.frame(at: -5)?.rect.origin == .zero)
        #expect(board.frame(at: .nan)?.rect.origin == .zero)
    }

    @Test func noStoryboardWithoutALength() throws {
        let details = try VideoDetails.parse(json: #"{"formats": [{"format_note": "storyboard", "width": 160, "height": 90, "rows": 5, "columns": 5, "fps": 0.5, "fragments": [{"url": "https://i.ytimg.com/a.jpg"}]}]}"#)
        #expect(details.storyboard == nil)
    }

    // MARK: Text

    @Test func shareLinks() {
        let video = Video(id: "abc123def45", channelId: "UC", channelTitle: "C", title: "T", publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
        #expect(video.shareURL().absoluteString == "https://www.youtube.com/watch?v=abc123def45")
        #expect(video.shareURL(at: 83.9).absoluteString == "https://www.youtube.com/watch?v=abc123def45&t=83s")
        #expect(video.shareURL(at: 0.4) == video.watchURL)
        #expect(video.shareURL(at: .nan) == video.watchURL)
    }

    @Test func countsAsYouTubeWritesThem() {
        #expect(Format.views(0) == "No views")
        #expect(Format.views(1) == "1 view")
        #expect(Format.views(950) == "950 views")
        #expect(Format.views(1_234_567) == "1.2M views")
        #expect(Format.likes(1) == "1 like")
        #expect(Format.likes(45_678) == "45K likes")
    }

    @Test func descriptionLinksAndTimestamps() throws {
        let runs = DescriptionText.runs("Intro 0:00\nMain 1:02:03 see https://example.com/a?b=1 and 16:9:1 or 12:345 #tag")
        #expect(runs == [
            .text("Intro "), .time(0, "0:00"), .text("\nMain "), .time(3723, "1:02:03"), .text(" see "),
            .link(try #require(URL(string: "https://example.com/a?b=1")), "https://example.com/a?b=1"),
            .text(" and 16:9:1 or 12:345 #tag"),
        ])
    }

    @Test func timestampsInsideLinksStayLinks() {
        let runs = DescriptionText.runs("https://example.com/t/1:23 ok")
        #expect(runs.count == 2)
        if case .link = runs.first {} else { Issue.record("Expected a link first, got \(runs)") }
    }

    @Test func readsTimes() {
        #expect(DescriptionText.seconds("1:23") == 83)
        #expect(DescriptionText.seconds("01:02:03") == 3723)
        #expect(DescriptionText.seconds("1:75") == nil)
        #expect(DescriptionText.seconds("1:75:00") == nil)
        #expect(DescriptionText.seconds("123") == nil)
        #expect(DescriptionText.runs("Plain text") == [.text("Plain text")])
        #expect(DescriptionText.runs("") == [])
    }
}

@MainActor
@Suite struct VideoDetailsStoreTests {
    let directory = FileManager.default.temporaryDirectory.appending(path: "details-tests-\(UUID().uuidString)")
    private let video = Video(id: "abc123def45", channelId: "UC", channelTitle: "C", title: "T", publishedAt: nil,
                              thumbnailURL: nil, isMembersOnly: false)

    /// Counts the lookups; answers after `delay`.
    @MainActor final class Fetches {
        var count = 0
        var answer = #"{"description": "Hi", "view_count": 10}"#
    }

    @Test func looksUpOnceAndKeepsItOnDisk() async throws {
        let fetches = Fetches()
        let store = VideoDetailsStore(directory: directory) { _ in
            fetches.count += 1
            try await Task.sleep(for: .milliseconds(20))
            return fetches.answer
        }
        // Two asks at once share one lookup.
        async let first = store.details(video)
        async let second = store.details(video)
        let (a, b) = try await (first, second)
        #expect(a == b)
        #expect(a.description == "Hi")
        #expect(fetches.count == 1)
        // A new run of the app reads the saved copy.
        let later = VideoDetailsStore(directory: directory) { _ in
            Issue.record("Looked up again")
            return "{}"
        }
        #expect(later.cached(video.id)?.viewCount == 10)
        #expect(try await later.details(video).viewCount == 10)
    }

    @Test func remembersDetailsFromAStreamLookup() throws {
        let store = VideoDetailsStore(directory: directory) { _ in "{}" }
        store.remember(VideoDetails(viewCount: 5), for: "x")
        #expect(store.cached("x")?.viewCount == 5)
        // Empty details aren't kept.
        store.remember(VideoDetails(), for: "y")
        #expect(store.cached("y") == nil)
        #expect(FileManager.default.fileExists(atPath: directory.appending(path: "x.json").path))
    }

    @Test func prunesOldDetailsOfVideosNotDownloaded() throws {
        let store = VideoDetailsStore(directory: directory) { _ in "{}" }
        store.remember(VideoDetails(viewCount: 1), for: "old")
        store.remember(VideoDetails(viewCount: 2), for: "kept")
        store.remember(VideoDetails(viewCount: 3), for: "new")
        let longAgo = Date.now.addingTimeInterval(-VideoDetailsStore.keepFor - 60)
        for id in ["old", "kept"] {
            try FileManager.default.setAttributes([.modificationDate: longAgo], ofItemAtPath: directory.appending(path: "\(id).json").path)
        }
        store.prune(keeping: ["kept"])
        let left = Set(try FileManager.default.contentsOfDirectory(atPath: directory.path))
        #expect(left == ["kept.json", "new.json"])
    }
}
