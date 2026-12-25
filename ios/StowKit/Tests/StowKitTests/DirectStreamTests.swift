import Foundation
import Testing
@testable import StowKit

/// YouTube's own `player` answer read as a stream (made-up answers).
@Suite struct DirectStreamTests {
    static let id = "aaaaaaaaaaa"
    let now = Date(timeIntervalSince1970: 1_799_990_000)

    static func format(_ itag: Int, _ mime: String, _ more: String) -> String {
        #"{"itag":\#(itag),"mimeType":"\#(mime)","url":"https://rr1.googlevideo.com/videoplayback?expire=1800000000&itag=\#(itag)",\#(more)}"#
    }

    static let formats = [
        format(299, #"video/mp4; codecs=\"avc1.64002a\""#, #""height":1080,"fps":60,"qualityLabel":"1080p60","bitrate":6000000"#),
        format(137, #"video/mp4; codecs=\"avc1.640028\""#, #""height":1080,"fps":30,"qualityLabel":"1080p","bitrate":4000000"#),
        format(266, #"video/mp4; codecs=\"avc1.640033\""#, #""height":2160,"fps":30,"qualityLabel":"2160p","bitrate":20000000"#),
        format(248, #"video/webm; codecs=\"vp9\""#, #""height":1080,"fps":60,"qualityLabel":"1080p60","bitrate":9000000"#),
        format(139, #"audio/mp4; codecs=\"mp4a.40.5\""#, #""bitrate":50000"#),
        format(140, #"audio/mp4; codecs=\"mp4a.40.2\""#, #""bitrate":130000"#),
        format(251, #"audio/webm; codecs=\"opus\""#, #""bitrate":160000"#),
    ]

    static func answer(status: String = "OK", reason: String = "", id: String = id, details: String = "", hls: Bool = true,
                       formats: [String] = formats, more: String = "") -> String {
        #"""
        {"playabilityStatus":{"status":"\#(status)","reason":"\#(reason)"},
         "videoDetails":{"videoId":"\#(id)","isLiveContent":false\#(details)},
         "streamingData":{"expiresInSeconds":"21540",
           \#(hls ? #""hlsManifestUrl":"https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1800000000/ei/x/file/index.m3u8","# : "")
           "adaptiveFormats":[\#(formats.joined(separator: ","))]}\#(more)}
        """#
    }

    private func parse(_ answer: String) throws -> StreamInfo {
        try DirectStream.parse(Data(answer.utf8), videoId: Self.id, now: now)
    }

    private func itag(_ url: URL?) -> String? {
        url.flatMap { URLComponents(url: $0, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "itag" }?.value }
    }

    @Test func playsYouTubesManifestWithItsSoundForListening() throws {
        let info = try parse(Self.answer())
        #expect(info.url.path.hasSuffix("index.m3u8"))
        #expect(info.audioURL == nil)
        #expect(info.height == nil)
        #expect(itag(info.listenURL) == "140")
        #expect(info.urlsExpireAt == Date(timeIntervalSince1970: 1_800_000_000))
        // The chapters and the storyboard aren't in it: the watch page looks the details up.
        #expect(info.details == nil)
        #expect(info.availableAt == nil)
    }

    @Test func withoutAManifestTheBestH264UpTo1080AndTheSound() throws {
        let info = try parse(Self.answer(hls: false))
        #expect(itag(info.url) == "299")
        #expect(info.height == 1080)
        #expect(itag(info.audioURL) == "140")
        #expect(info.headers["User-Agent"] == DirectStream.userAgent)
    }

    @Test func aDubbedVideoKeepsItsOwnLanguage() throws {
        let formats = [
            Self.format(1, #"audio/mp4; codecs=\"mp4a.40.2\""#, #""bitrate":131000,"audioTrack":{"displayName":"French","audioIsDefault":false}"#),
            Self.format(2, #"audio/mp4; codecs=\"mp4a.40.2\""#, #""bitrate":129000,"isDrc":true,"audioTrack":{"displayName":"English original","audioIsDefault":true}"#),
            Self.format(3, #"audio/mp4; codecs=\"mp4a.40.2\""#, #""bitrate":128000,"audioTrack":{"displayName":"English original","audioIsDefault":true}"#),
        ]
        #expect(itag(try parse(Self.answer(formats: formats)).listenURL) == "3")
    }

    @Test func whatItCantSettleGoesToYtDlp() {
        for answer in [
            Self.answer(status: "LOGIN_REQUIRED", reason: "Sign in to confirm your age"),
            Self.answer(status: "UNPLAYABLE", reason: "Join this channel to get access"),
            Self.answer(id: "bbbbbbbbbbb"),
            Self.answer(details: #","isLive":true"#),
            Self.answer(details: #","isUpcoming":true"#),
            Self.answer(details: #","isPostLiveDvr":true"#),
            Self.answer(hls: false, formats: []),
            // Only the picture, and only VP9.
            Self.answer(hls: false, formats: [Self.formats[0]]),
            Self.answer(hls: false, formats: [Self.formats[3], Self.formats[5]]),
            "{}", "<html>",
        ] {
            #expect(throws: (any Error).self) { try parse(answer) }
        }
    }

    @Test func linksHeldBackForAdsSayUntilWhen() throws {
        let placement = { (kind: String, ad: String) in
            #"{"adPlacementRenderer":{"config":{"adPlacementConfig":{"kind":"\#(kind)"}},"renderer":{"instreamVideoAdRenderer":\#(ad)}}}"#
        }
        let start = "AD_PLACEMENT_KIND_START"
        // Skippable after 5 s; then a 6 s one that isn't; one in the middle of the video doesn't count.
        let more = #","adPlacements":[\#(placement(start, #"{"skipOffsetMilliseconds":5000,"playerVars":"length_seconds=30"}"#)),\#(placement(start, #"{"playerVars":"a=b&length_seconds=6"}"#)),\#(placement("AD_PLACEMENT_KIND_MILLISECONDS", #"{"playerVars":"length_seconds=15"}"#))]"#
        #expect(try parse(Self.answer(more: more)).availableAt == now.addingTimeInterval(11))
        // The newer shape, one ad alone or several in a row.
        let ad = #"{"instreamVideoAdRenderer":{"playerVars":"length_seconds=15"}}"#
        let layout = { (content: String) in #"{"playerBytesAdLayoutRenderer":{"renderingContent":\#(content)}}"# }
        let slot = { (event: String, content: String) in
            #"{"adSlotRenderer":{"adSlotMetadata":{"triggerEvent":"\#(event)"},"fulfillmentContent":{"fulfilledLayout":\#(layout(content))}}}"#
        }
        let row = #"{"playerBytesSequentialLayoutRenderer":{"sequentialLayouts":[\#(layout(ad)),\#(layout(ad))]}}"#
        let before = "SLOT_TRIGGER_EVENT_BEFORE_CONTENT"
        #expect(try parse(Self.answer(more: #","adSlots":[\#(slot(before, ad))]"#)).availableAt == now.addingTimeInterval(15))
        #expect(try parse(Self.answer(more: #","adSlots":[\#(slot(before, row)),\#(slot("OTHER", ad))]"#)).availableAt == now.addingTimeInterval(30))
    }

    @Test func asksWithoutCookiesAndAsTheFastClient() async throws {
        let server = StubServer { _ in (200, Self.answer()) }
        let direct = DirectStream(session: server.session)
        _ = try await direct.stream(videoId: Self.id)
        let request = try #require(server.requests.first)
        #expect(server.requests.count == 1)
        #expect(request.method == "POST")
        #expect(request.path == "/youtubei/v1/player")
        #expect(request.headers["Cookie"] == nil)
        #expect(request.json["videoId"] as? String == Self.id)
        let client = (request.json["context"] as? [String: Any])?["client"] as? [String: Any]
        #expect(client?["clientName"] as? String == "IOS_PRODUCER")
        #expect(direct.refusedAt == nil)
    }

    @Test func onlyBeingTakenForARobotCountsAsRefused() async throws {
        let server = StubServer { _ in (200, Self.answer(status: "LOGIN_REQUIRED", reason: "Sign in to confirm your age")) }
        let direct = DirectStream(session: server.session)
        await #expect(throws: (any Error).self) { try await direct.stream(videoId: Self.id) }
        #expect(direct.refusedAt == nil)
        server.setHandler { _ in (200, Self.answer(status: "LOGIN_REQUIRED", reason: "Sign in to confirm you’re not a bot")) }
        await #expect(throws: (any Error).self) { try await direct.stream(videoId: Self.id) }
        #expect(direct.refusedAt != nil)
    }

    @Test func membersOnlyAndLiveVideosArentAsked() {
        func video(members: Bool = false, live: String? = nil) -> Video {
            Video(id: Self.id, channelId: "UCa", channelTitle: "A", title: "T", publishedAt: nil, thumbnailURL: nil, isMembersOnly: members, liveStatus: live)
        }
        #expect(DirectStream.canAsk(video()))
        #expect(!DirectStream.canAsk(video(members: true)))
        #expect(!DirectStream.canAsk(video(live: "live")))
        #expect(!DirectStream.canAsk(video(live: "upcoming")))
    }
}

/// Looking ahead of taps after YouTube refused, and asking again after a stream failed.
@MainActor
@Suite struct StreamRefusalTests {
    let fake = FakeLookup()
    let clock = TestClock()

    private func video(_ id: String) -> Video {
        Video(id: id, channelId: "UCa", channelTitle: "A", title: id, publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
    }

    @Test func nothingIsLookedUpAheadForTenMinutesButATapStillAsks() async throws {
        let fake = fake, clock = clock
        let cache = StreamCache(now: { clock.now }) { video, _ in try await fake(video) }
        let refused = clock.now
        cache.refusedAt = { refused }
        clock.now = refused.addingTimeInterval(9 * 60)
        cache.prefetch([video("a")])
        cache.lookAhead(video("b"))
        try await Task.sleep(for: .milliseconds(50))
        #expect(fake.calls.isEmpty)
        _ = try await cache.stream(video("c"))
        #expect(fake.calls == ["c"])
        clock.now = refused.addingTimeInterval(10 * 60)
        cache.prefetch([video("a")])
        for _ in 0..<100 where fake.calls.count < 2 { try await Task.sleep(for: .milliseconds(10)) }
        #expect(fake.calls == ["c", "a"])
    }

    @Test func aRefusalStopsTheOnesWaiting() async throws {
        let fake = fake, clock = clock
        var refusedAt: Date?
        let cache = StreamCache(now: { clock.now }) { video, _ in
            defer { refusedAt = clock.now }
            return try await fake(video)
        }
        cache.refusedAt = { refusedAt }
        cache.prefetch([video("a"), video("b"), video("c")])
        #expect(await eventually { refusedAt != nil })
        // Time for the next one to start, if it were going to.
        try await Task.sleep(for: .milliseconds(100))
        #expect(fake.calls == ["a"])
    }

    @Test func aStreamThatStoppedWorkingIsAskedTheThoroughWay() async throws {
        var again: [Bool] = []
        let fake = fake
        let cache = StreamCache { video, thorough in
            again.append(thorough)
            return try await fake(video)
        }
        _ = try await cache.stream(video("a"))
        _ = try await cache.stream(video("a"), fresh: true)
        #expect(again == [false, true])
    }
}
