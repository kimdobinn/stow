import Foundation
import Testing
@testable import StowKit

/// Titles in the language picked: asking YouTube, what's kept, and what the screens get.
@Suite struct TitleLookupTests {
    private static func answer(_ titles: [(String, String)], unplayable: Set<String> = []) -> String {
        let videos = titles.map { id, title -> [String: Any] in
            var video: [String: Any] = ["videoId": id, "title": ["simpleText": title]]
            if unplayable.contains(id) { video["unplayableText"] = ["simpleText": title] }
            return ["playlistPanelVideoRenderer": video]
        }
        let root = ["contents": ["twoColumnWatchNextResults": ["playlist": ["playlist": ["contents": videos]]]]]
        return String(decoding: try! JSONSerialization.data(withJSONObject: root), as: UTF8.self)
    }

    /// A YouTube that makes no playlist when one of the videos is gone. The playlist's name is its videos.
    private static func youtube(gone: Set<String> = []) -> StubServer {
        StubServer { request in
            if request.path == "/watch_videos" {
                let ids = request.query["video_ids"]![0].split(separator: ",").map(String.init)
                let list = gone.isDisjoint(with: ids) ? "&list=" + ids.joined(separator: "_") : ""
                return (303, "https://www.youtube.com/watch?v=\(ids[0])\(list)")
            }
            let ids = (request.json["playlistId"] as! String).split(separator: "_").map(String.init)
            return (200, answer(ids.map { ($0, "제목 \($0)") }))
        }
    }

    private static func lookup(_ server: StubServer) -> TitleLookup { TitleLookup(web: YouTubeWeb(session: server.session), pause: .zero) }

    @Test func twoRequestsForManyVideos() async throws {
        let server = Self.youtube()
        let titles = try await Self.lookup(server).titles(["video000001", "video000002"], hl: "zu")
        #expect(titles == ["video000001": "제목 video000001", "video000002": "제목 video000002"])
        #expect(server.requests.map(\.path) == ["/watch_videos", "/youtubei/v1/next"])
        let client = (server.requests[1].json["context"] as? [String: Any])?["client"] as? [String: Any]
        #expect(client?["hl"] as? String == "zu" && client?["clientName"] as? String == "WEB")
        // Nothing of an account.
        #expect(server.requests.allSatisfy { $0.headers["Cookie"] == "SOCS=CAI" && $0.headers["Authorization"] == nil })
    }

    @Test func aVideoThatIsGoneDoesntTakeTheOthersWithIt() async throws {
        let ids = (1...8).map { "video00000\($0)" }
        let server = Self.youtube(gone: [ids[2]])
        let titles = try await Self.lookup(server).titles(ids, hl: "en")
        #expect(Set(titles.keys) == Set(ids).subtracting([ids[2]]))
        // 8, then 4 4, then 2 2, then 1 1; an answer for each part that had a playlist.
        #expect(server.requests.filter { $0.path == "/watch_videos" }.count == 7)
        #expect(server.requests.filter { $0.path != "/watch_videos" }.count == 3)
    }

    @Test func readsTitlesButNotYouTubesPlaceholders() throws {
        let json = Self.answer([("video000001", "[출장] 진짜 제목"), ("video000002", "[Ividiyo eyimfihlo]"), ("video000003", "[Live]")],
                               unplayable: ["video000002"])
        #expect(try TitleLookup.parse(Data(json.utf8)) == ["video000001": "[출장] 진짜 제목", "video000003": "[Live]"])
        let runs = #"{"contents":{"twoColumnWatchNextResults":{"playlist":{"playlist":{"contents":[{"playlistPanelVideoRenderer":{"videoId":"video000004","title":{"runs":[{"text":"두 "},{"text":"조각"}]}}}]}}}}}"#
        #expect(try TitleLookup.parse(Data(runs.utf8)) == ["video000004": "두 조각"])
        #expect(throws: (any Error).self) { try TitleLookup.parse(Data("{}".utf8)) }
    }

    @Test func refusalsAreErrors() async throws {
        for status in [200, 403, 429, 500] {
            let server = StubServer { _ in (status, "") }
            await #expect(throws: (any Error).self) { try await Self.lookup(server).titles(["video000001"], hl: "zu") }
            #expect(server.requests.count == 1)
        }
        // Sent to a page that isn't a video's (a check for robots).
        #expect(throws: (any Error).self) { try TitleLookup.playlist(location: "https://www.google.com/sorry/index?continue=x") }
        #expect(try TitleLookup.playlist(location: "https://www.youtube.com/watch?v=video000001") == nil)
        #expect(try TitleLookup.playlist(location: "https://www.youtube.com/watch?v=video000001&list=TLGG1") == "TLGG1")
    }
}

/// Titles from memory, by language; remembers what it was asked.
private final class FakeTitles: TitleLooking, @unchecked Sendable {
    static let batch = 2
    private let lock = NSLock()
    private var _asked: [(ids: [String], hl: String)] = []
    var titles: [String: [String: String]] = [:]
    var asked: [(ids: [String], hl: String)] { lock.withLock { _asked } }
    /// The next calls fail with these, one each.
    private var _failures: [StandaloneError] = []
    func fail(with errors: [StandaloneError]) { lock.withLock { _failures = errors } }

    func titles(_ ids: [String], hl: String) async throws -> [String: String] {
        try lock.withLock {
            _asked.append((ids, hl))
            if !_failures.isEmpty { throw _failures.removeFirst() }
            return (titles[hl] ?? [:]).filter { ids.contains($0.key) }
        }
    }
}

@MainActor
@Suite struct VideoTitlesTests {
    private final class Waits: @unchecked Sendable {
        private let lock = NSLock()
        private var _all: [Duration] = []
        var all: [Duration] { lock.withLock { _all } }
        func add(_ wait: Duration) { lock.withLock { _all.append(wait) } }
    }

    private final class Clock { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    private func video(_ id: String, _ title: String, members: Bool = false) -> Video {
        Video(id: id, channelId: "UCa", channelTitle: "A", title: title, publishedAt: nil, thumbnailURL: nil, isMembersOnly: members)
    }

    @Test func plainEnglishIsNeverLookedUp() {
        #expect(VideoTitles.isSettled("Chicken for Breakfast? $5 – “really” 🍗", .english))
        #expect(!VideoTitles.isSettled("치킨 BBQ", .english))
        #expect(!VideoTitles.isSettled("Café", .english))
        #expect(!VideoTitles.isSettled("Chicken for Breakfast?", .original))
    }

    @Test func showsWhatIsKnownAndAsksForTheRest() {
        let clock = Clock()
        let titles = VideoTitles(directory: temporaryDirectory(), lookup: nil, now: { clock.now })
        let english = video("video000001", "Chicken for Breakfast?")
        #expect(titles.needs(english, in: .original) && !titles.needs(english, in: .english))
        #expect(titles.shown(english, in: .original) == "Chicken for Breakfast?")
        titles.remember(["video000001": "아침부터 치킨?"], for: [english], in: .original)
        #expect(titles.shown(english, in: .original) == "아침부터 치킨?")
        #expect(titles.shown(english, in: .english) == "Chicken for Breakfast?")
        #expect(!titles.needs(english, in: .original))
        // Another list already gives the original.
        #expect(!titles.needs(video("video000001", "아침부터 치킨?"), in: .original))
        // Only with the account.
        #expect(!titles.needs(video("video000002", "Members", members: true), in: .original))
    }

    @Test func aRenamedVideoIsAskedForAgain() {
        let clock = Clock()
        let titles = VideoTitles(directory: temporaryDirectory(), lookup: nil, now: { clock.now })
        titles.remember(["video000001": "처음"], for: [video("video000001", "First")], in: .original)
        let renamed = video("video000001", "Second")
        #expect(!titles.needs(renamed, in: .original))
        clock.now += 3_601
        #expect(titles.needs(renamed, in: .original))
        titles.remember(["video000001": "둘째"], for: [renamed], in: .original)
        clock.now += 3_601
        #expect(!titles.needs(renamed, in: .original) && !titles.needs(video("video000001", "First"), in: .original))
        #expect(titles.shown(renamed, in: .original) == "둘째")
    }

    @Test func aVideoThatIsGoneWaitsAWeek() {
        let clock = Clock()
        let titles = VideoTitles(directory: temporaryDirectory(), lookup: nil, now: { clock.now })
        let gone = video("video000001", "Gone")
        titles.remember([:], for: [gone], in: .original)
        #expect(titles.shown(gone, in: .original) == "Gone")
        clock.now += 6 * 86_400
        #expect(!titles.needs(gone, in: .original))
        clock.now += 2 * 86_400
        #expect(titles.needs(gone, in: .original))
    }

    @Test func keptBetweenLaunchesAndNotForever() {
        let clock = Clock()
        let directory = temporaryDirectory()
        let titles = VideoTitles(directory: directory, lookup: nil, now: { clock.now })
        titles.remember(["video000001": "처음"], for: [video("video000001", "First")], in: .original)
        #expect(VideoTitles(directory: directory, lookup: nil).shown(video("video000001", "First"), in: .original) == "처음")
        clock.now += 60
        let many = (0..<VideoTitles.limit).map { video("many\(1_000_000 + $0)", "x") }
        titles.remember([:], for: many, in: .original)
        #expect(titles.entries[.original]?.count == VideoTitles.limit)
        #expect(titles.entries[.original]?["video000001"] == nil)
    }

    @Test func asksInBatchesAndTriesAgainAfterAFailure() async {
        let fake = FakeTitles(), waits = Waits()
        fake.titles = ["zu": ["video000001": "하나", "video000002": "둘", "video000003": "셋"]]
        fake.fail(with: [.network("offline"), .network("offline"), .rateLimited])
        let titles = VideoTitles(directory: temporaryDirectory(), lookup: fake, sleep: { waits.add($0) })
        let videos = [video("video000001", "One"), video("video000002", "Two"), video("video000003", "Three")]
        titles.language = { .original }
        titles.videos = { videos }
        titles.wake()
        #expect(await eventually { titles.shown(videos[2], in: .original) == "셋" && waits.all.count == 5 })
        let first = ["video000001", "video000002"]
        #expect(fake.asked.map(\.ids) == [first, first, first, first, ["video000003"]])
        #expect(waits.all == [.seconds(10), .seconds(20), .seconds(900), .milliseconds(1500), .milliseconds(1500)])
    }

    @Test func aFailureIsTriedAgainSoonARefusalIsnt() {
        let offline = StandaloneError.network("offline")
        #expect((1...3).map { VideoTitles.afterFailure(offline, failures: $0) } == [.seconds(10), .seconds(20), .seconds(40)])
        #expect(VideoTitles.afterFailure(offline, failures: 50) == .seconds(900))
        #expect(VideoTitles.afterFailure(StandaloneError.rateLimited, failures: 1) == .seconds(900))
        #expect(VideoTitles.afterFailure(StandaloneError.server(503), failures: 1) == .seconds(900))
    }

    @Test func untilPickedItGoesByTheAppsLanguage() {
        let defaults = freshDefaults()
        let prefs = Prefs(defaults: defaults)
        prefs.language = .ko
        #expect(prefs.titleLanguage == .original)
        prefs.language = .en
        #expect(prefs.titleLanguage == .english)
        #expect(defaults.string(forKey: "titleLanguage") == nil)
        prefs.titleLanguage = .original
        prefs.language = .ko
        prefs.language = .en
        #expect(prefs.titleLanguage == .original)
        #expect(Prefs(defaults: defaults).titleLanguage == .original)
    }

    @Test func everyScreenGetsThePickedTitle() async throws {
        let fake = FakeTitles()
        fake.titles = ["zu": ["qrmxD0oQT94": "아침부터 치킨?"]]
        let repository = Repository(youtube: FakeYouTube(), demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                                    network: FixedNetwork(.offline), titleLookup: fake)
        repository.prefs.titleLanguage = .original
        #expect(fake.asked.isEmpty, "nothing before the app starts")
        repository.start()
        // The feeds' videos first.
        #expect(await eventually { repository.item("qrmxD0oQT94")?.video.title == "아침부터 치킨?" })
        #expect(fake.asked.first?.ids == ["qrmxD0oQT94", "9bZkp7q19f0"])
        #expect(repository.recommended.first?.video.title == "아침부터 치킨?")
        // Back to English at once, without asking.
        repository.prefs.titleLanguage = .english
        #expect(repository.item("qrmxD0oQT94")?.video.title.hasPrefix("[Hungry on Business") == true)
        repository.prefs.titleLanguage = .original
        #expect(repository.item("qrmxD0oQT94")?.video.title == "아침부터 치킨?")
    }
}
