import CoreGraphics
import Foundation
import Testing
@testable import StowKit

/// A lookup that counts its calls and, while held, waits (until released or canceled).
@MainActor
final class FakeLookup {
    var calls: [String] = []
    var canceled: [String] = []
    var held = false
    var expire = "1800000000"

    func callAsFunction(_ video: Video) async throws -> StreamInfo {
        calls.append(video.id)
        do {
            while held { try await Task.sleep(for: .milliseconds(5)) }
        } catch {
            canceled.append(video.id)
            throw error
        }
        return StreamInfo(url: URL(string: "https://rr1.googlevideo.com/videoplayback?expire=\(expire)&id=\(video.id)&n=\(calls.count)")!)
    }
}

/// A clock the test moves.
@MainActor
final class TestClock {
    var now = Date(timeIntervalSince1970: 1_799_990_000)
}

@MainActor
@Suite struct StreamCacheTests {
    let fake = FakeLookup()
    let clock = TestClock()
    let cache: StreamCache

    init() {
        let fake = fake
        let clock = clock
        cache = StreamCache(now: { clock.now }) { try await fake($0) }
    }

    private func video(_ id: String, live: String? = nil) -> Video {
        Video(id: id, channelId: "UCa", channelTitle: "A", title: id, publishedAt: nil, thumbnailURL: nil,
              isMembersOnly: false, liveStatus: live)
    }

    // MARK: How long a stream is kept

    @Test func keptUntilFiveMinutesBeforeTheURLsExpire() throws {
        let lookedUp = Date(timeIntervalSince1970: 1_799_990_000)
        let info = StreamInfo(url: try #require(URL(string: "https://rr1.googlevideo.com/videoplayback?expire=1800000000&itag=18")))
        #expect(StreamCache.validUntil(info, lookedUpAt: lookedUp) == Date(timeIntervalSince1970: 1_800_000_000 - 300))
        // HLS manifests carry it in the path.
        let hls = StreamInfo(url: try #require(URL(string: "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1800000000/ei/x/file/index.m3u8")))
        #expect(StreamCache.validUntil(hls, lookedUpAt: lookedUp) == Date(timeIntervalSince1970: 1_800_000_000 - 300))
        // The earliest of video and audio counts; yt-dlp's own figure wins.
        let pair = StreamInfo(url: try #require(URL(string: "https://x.googlevideo.com/v?expire=1800000000")),
                              audioURL: URL(string: "https://x.googlevideo.com/a?expire=1799999000"))
        #expect(StreamCache.validUntil(pair, lookedUpAt: lookedUp) == Date(timeIntervalSince1970: 1_799_999_000 - 300))
        var said = info
        said.expiresAt = Date(timeIntervalSince1970: 1_799_995_000)
        #expect(StreamCache.validUntil(said, lookedUpAt: lookedUp) == Date(timeIntervalSince1970: 1_799_995_000 - 300))
    }

    @Test func fourHoursWhenTheURLsDontSay() throws {
        let lookedUp = Date(timeIntervalSince1970: 1_799_990_000)
        let info = StreamInfo(url: try #require(URL(string: "https://example.invalid/video.m3u8")))
        #expect(StreamCache.validUntil(info, lookedUpAt: lookedUp) == lookedUp.addingTimeInterval(4 * 3600))
    }

    @Test func aSecondPlayNeedsNoLookupUntilTheURLsExpire() async throws {
        let first = try await cache.stream(video("aaaaaaaaaaa"))
        let again = try await cache.stream(video("aaaaaaaaaaa"))
        #expect(first == again)
        #expect(fake.calls == ["aaaaaaaaaaa"])
        // Within the last five minutes it's looked up again.
        clock.now = Date(timeIntervalSince1970: 1_800_000_000 - 299)
        let later = try await cache.stream(video("aaaaaaaaaaa"))
        #expect(later != first)
        #expect(fake.calls == ["aaaaaaaaaaa", "aaaaaaaaaaa"])
    }

    @Test func freshLooksUpAgainAndReplacesTheKeptOne() async throws {
        let first = try await cache.stream(video("aaaaaaaaaaa"))
        let fresh = try await cache.stream(video("aaaaaaaaaaa"), fresh: true)
        #expect(fresh != first)
        #expect(try await cache.stream(video("aaaaaaaaaaa")) == fresh)
        #expect(fake.calls.count == 2)
    }

    @Test func failuresAreNotKept() async throws {
        let failing = StreamCache { _ in throw StowError.server("Video unavailable") }
        await #expect(throws: StowError.self) { try await failing.stream(video("aaaaaaaaaaa")) }
        #expect(failing.cached("aaaaaaaaaaa") == nil)
        #expect(!failing.isLookingUp("aaaaaaaaaaa"))
    }

    // MARK: One lookup at a time

    @Test func aTapDuringAPrefetchWaitsForTheSameLookup() async throws {
        fake.held = true
        cache.prefetch([video("aaaaaaaaaaa")])
        #expect(await eventually { fake.calls == ["aaaaaaaaaaa"] })
        let tap = Task { try await cache.stream(video("aaaaaaaaaaa")) }
        try await Task.sleep(for: .milliseconds(30))
        fake.held = false
        _ = try await tap.value
        #expect(fake.calls == ["aaaaaaaaaaa"])
        #expect(cache.cached("aaaaaaaaaaa") != nil)
    }

    @Test func twoTapsShareOneLookup() async throws {
        fake.held = true
        let one = Task { try await cache.stream(video("aaaaaaaaaaa")) }
        let two = Task { try await cache.stream(video("aaaaaaaaaaa")) }
        #expect(await eventually { cache.isLookingUp("aaaaaaaaaaa") })
        try await Task.sleep(for: .milliseconds(30))
        fake.held = false
        #expect(try await one.value == two.value)
        #expect(fake.calls == ["aaaaaaaaaaa"])
    }

    @Test func aTapOnAnotherVideoStopsThePrefetch() async throws {
        fake.held = true
        cache.prefetch([video("aaaaaaaaaaa"), video("bbbbbbbbbbb")])
        #expect(await eventually { fake.calls == ["aaaaaaaaaaa"] })
        let tap = Task { try await cache.stream(video("ccccccccccc")) }
        #expect(await eventually { fake.canceled == ["aaaaaaaaaaa"] })
        fake.held = false
        _ = try await tap.value
        #expect(cache.cached("aaaaaaaaaaa") == nil)
        // The next prefetch waited for the tap's lookup, then went on.
        #expect(await eventually { cache.cached("bbbbbbbbbbb") != nil })
        #expect(fake.calls == ["aaaaaaaaaaa", "ccccccccccc", "bbbbbbbbbbb"])
    }

    @Test func prefetchesSkipWhatsKept() async throws {
        _ = try await cache.stream(video("aaaaaaaaaaa"))
        cache.prefetch([video("aaaaaaaaaaa"), video("bbbbbbbbbbb")])
        #expect(await eventually { cache.cached("bbbbbbbbbbb") != nil })
        #expect(fake.calls == ["aaaaaaaaaaa", "bbbbbbbbbbb"])
    }

    @Test func aFewPrefetchesAMinuteAtMost() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let limit = StreamCache.prefetchesPerMinute
        #expect(StreamCache.prefetchWait(starts: [], now: now) == 0)
        let under = (1..<limit).map { now.addingTimeInterval(-Double($0)) }
        #expect(StreamCache.prefetchWait(starts: under, now: now) == 0)
        let full = under + [now.addingTimeInterval(-50)]
        #expect(StreamCache.prefetchWait(starts: full, now: now) == 10)
        // Older than a minute: forgotten.
        let old = under + [now.addingTimeInterval(-61)]
        #expect(StreamCache.prefetchWait(starts: old, now: now) == 0)
    }

    // MARK: What to prefetch

    @Test func picksTheFirstFewWhollyOnScreenThatWouldStream() {
        func item(_ id: String, live: String? = nil, downloaded: Bool = false) -> VideoItem {
            VideoItem(video: video(id, live: live),
                      sent: nil,
                      local: downloaded ? LocalVideo(id: id, state: .downloaded, fileName: "\(id).mp4") : nil,
                      watchedOnMac: false)
        }
        let items = ["above": item("above"), "down": item("down", downloaded: true), "live": item("live", live: "live"),
                     "first": item("first"), "second": item("second"), "third": item("third"),
                     "cut": item("cut"), "upcoming": item("upcoming", live: "is_upcoming")]
        let viewport = CGRect(x: 0, y: 100, width: 400, height: 700)
        let places: [String: CGRect] = [
            "above": CGRect(x: 0, y: 40, width: 400, height: 200),   // partly above
            "down": CGRect(x: 0, y: 100, width: 400, height: 100),
            "live": CGRect(x: 0, y: 200, width: 400, height: 100),
            "upcoming": CGRect(x: 0, y: 250, width: 400, height: 50),
            "second": CGRect(x: 0, y: 400, width: 400, height: 100),
            "first": CGRect(x: 0, y: 300, width: 400, height: 100),
            "third": CGRect(x: 0, y: 500, width: 400, height: 100),
            "cut": CGRect(x: 0, y: 750, width: 400, height: 100),     // partly below
        ]
        let picked = StreamPrefetch.pick(places: places, viewport: viewport) { items[$0] }
        #expect(picked.map(\.id) == ["first", "second", "third"])
        #expect(StreamPrefetch.pick(places: places, viewport: .zero) { items[$0] }.isEmpty)
    }

    @Test func liveAndUpcomingAreNotLookedUpAhead() {
        #expect(video("a", live: "live").isLiveOrUpcoming)
        #expect(video("a", live: "is_upcoming").isLiveOrUpcoming)
        #expect(!video("a", live: "wasLive").isLiveOrUpcoming)
        #expect(!video("a", live: "unknown").isLiveOrUpcoming)
        #expect(!video("a").isLiveOrUpcoming)
    }

    // MARK: The repository

    @Test func demoModeDoesntPrefetch() async throws {
        let youtube = FakeYouTube()
        let repository = Repository(config: nil, youtube: youtube, demo: true, defaults: freshDefaults(),
                                    directory: temporaryDirectory(), tokenStore: InMemoryTokenStore(), network: FixedNetwork(.wifi))
        repository.prefetchStreams([video("aaaaaaaaaaa")])
        try await Task.sleep(for: .milliseconds(50))
        #expect(repository.streams.cached("aaaaaaaaaaa") == nil)
        // A tap still goes through the cache.
        let info = try await repository.stream(video("aaaaaaaaaaa"))
        #expect(repository.streams.cached("aaaaaaaaaaa") == info)
    }
}

@Suite struct StreamQualityTests {
    @Test func eachQualityCapsTheResolutionAndAutoStopsAt1080p() {
        #expect(StreamQuality.auto.maximumResolution == CGSize(width: 1920, height: 1920))
        #expect(StreamQuality.p1080.maximumResolution == CGSize(width: 1920, height: 1920))
        #expect(StreamQuality.p720.maximumResolution == CGSize(width: 1280, height: 1280))
        #expect(StreamQuality.p480.maximumResolution == CGSize(width: 854, height: 854))
        #expect(StreamQuality.p360.maximumResolution == CGSize(width: 640, height: 640))
        #expect(StreamQuality.auto.label == "Auto")
        #expect(StreamQuality.p720.label == "720p")
    }

    @Test func aCapHoldsWideAndUprightVideosOfThatQuality() {
        let cap = StreamQuality.p720.maximumResolution
        func fits(_ width: CGFloat, _ height: CGFloat) -> Bool { width <= cap.width && height <= cap.height }
        #expect(fits(1280, 720))
        #expect(fits(720, 1280))
        #expect(!fits(1920, 1080))
        #expect(!fits(1080, 1920))
    }

    @Test func namesWhatsPlayingAsYouTubeWould() {
        #expect(StreamQuality.height(forPresentation: CGSize(width: 1280, height: 720)) == 720)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 720, height: 1280)) == 720)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 854, height: 480)) == 480)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 1280, height: 534)) == 720)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 640, height: 360)) == 360)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 1440, height: 1080)) == 1080)
        #expect(StreamQuality.height(forPresentation: CGSize(width: 256, height: 144)) == 144)
        #expect(StreamQuality.height(forPresentation: .zero) == nil)
    }

    @MainActor @Test func theChoiceIsKept() {
        let defaults = freshDefaults()
        #expect(Prefs(defaults: defaults).streamQuality == .auto)
        Prefs(defaults: defaults).streamQuality = .p480
        #expect(Prefs(defaults: defaults).streamQuality == .p480)
        defaults.set("p4320", forKey: "streamQuality")
        #expect(Prefs(defaults: defaults).streamQuality == .auto)
    }
}
