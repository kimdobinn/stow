import Foundation
import Testing
@testable import StowKit

private func video(_ id: String, channel: String = "UCa", published: Date? = nil, seconds: Int? = nil, live: String? = nil) -> Video {
    Video(id: id, channelId: channel, channelTitle: channel, title: id, publishedAt: published,
          thumbnailURL: nil, isMembersOnly: false, liveStatus: live, durationSeconds: seconds)
}

private let base = Date(timeIntervalSince1970: 1_800_000_000)

@Suite struct SearchFiltersTests {
    @Test func spValuesAreYouTubesOwn() {
        // Videos only, as ytsearch asks, whatever else is picked.
        #expect(SearchFilters().sp == "EgIQAQ==")
        #expect(SearchFilters(uploadDate: .today).sp == "EgQIAhAB")
        #expect(SearchFilters(uploadDate: .thisWeek).sp == "EgQIAxAB")
        #expect(SearchFilters(uploadDate: .thisMonth).sp == "EgQIBBAB")
        #expect(SearchFilters(uploadDate: .thisYear).sp == "EgQIBRAB")
        #expect(SearchFilters(length: .under4).sp == "EgQQARgB")
        #expect(SearchFilters(length: .between4And20).sp == "EgQQARgD")
        #expect(SearchFilters(length: .over20).sp == "EgQQARgC")
        #expect(SearchFilters(sort: .uploadDate).sp == "CAISAhAB")
        #expect(SearchFilters(sort: .viewCount).sp == "CAMSAhAB")
        #expect(SearchFilters(uploadDate: .today, length: .over20, sort: .viewCount).sp == "CAMSBggCEAEYAg==")
    }

    @Test func theResultsURLEscapesTheQueryAndSp() {
        #expect(SearchFilters(uploadDate: .today).resultsURL(for: "lofi beats")
                == "https://www.youtube.com/results?search_query=lofi%20beats&sp=EgQIAhAB")
        #expect(SearchFilters(length: .any, sort: .relevance).resultsURL(for: "a+b/c=d & é")
                == "https://www.youtube.com/results?search_query=a%2Bb%2Fc%3Dd%20%26%20%C3%A9&sp=EgIQAQ%3D%3D")
    }

    @Test func defaultIsNoFilter() {
        #expect(SearchFilters().isDefault)
        #expect(!SearchFilters(sort: .uploadDate).isDefault)
        #expect(SearchFilters.Length.listed == [.any, .under4, .between4And20, .over20])
    }
}

@Suite struct ContinueWatchingTests {
    private func streamed(_ id: String, at positionMs: Int, of durationMs: Int, minutesAgo: Double, seconds: Int? = nil,
                          watched: Bool = false, live: String? = nil) -> VideoItem {
        VideoItem(video: video(id, seconds: seconds, live: live), sent: nil, local: nil, watchedOnMac: watched,
                  saved: SavedPosition(positionMs: positionMs, durationMs: durationMs, updatedAt: base.addingTimeInterval(-minutesAgo * 60)))
    }

    @Test func partwayUnwatchedLatestFirst() {
        let items = [
            streamed("peek0000001", at: 10_000, of: 600_000, minutesAgo: 1),     // under 3 %
            streamed("half0000001", at: 300_000, of: 600_000, minutesAgo: 30),
            streamed("near0000001", at: 580_000, of: 600_000, minutesAgo: 2),    // past 95 %: finished
            streamed("done0000001", at: 300_000, of: 600_000, minutesAgo: 3, watched: true),
            streamed("late0000001", at: 100_000, of: 600_000, minutesAgo: 5),
            streamed("live0000001", at: 100_000, of: 600_000, minutesAgo: 4, live: "is_live"),
            // The length from the video when the place has none.
            streamed("nolen000001", at: 60_000, of: 0, minutesAgo: 10, seconds: 600),
            streamed("unknown0001", at: 60_000, of: 0, minutesAgo: 9),
        ]
        #expect(ContinueWatching.shelf(items).map(\.id) == ["late0000001", "nolen000001", "half0000001"])
    }

    @Test func aDownloadUsesItsOwnPlace() {
        var local = LocalVideo(id: "down0000001", state: .downloaded, fileName: "d.mp4", durationMs: 600_000, positionMs: 200_000)
        local.updatedAt = base
        let item = VideoItem(video: video("down0000001"), sent: nil, local: local, watchedOnMac: false,
                             saved: SavedPosition(positionMs: 5_000, durationMs: 600_000))
        #expect(ContinueWatching.shelf([item]).map(\.id) == ["down0000001"])
        local.positionMs = 0
        #expect(ContinueWatching.shelf([VideoItem(video: video("down0000001"), sent: nil, local: local, watchedOnMac: false)]).isEmpty)
    }

    @Test func atMostTen() {
        let items = (0..<14).map { streamed(String(format: "vid%08d", $0), at: 100_000, of: 600_000, minutesAgo: Double($0)) }
        let shelf = ContinueWatching.shelf(items)
        #expect(shelf.count == 10)
        #expect(shelf.first?.id == "vid00000000")
    }
}

@Suite struct AutoDownloadTests {
    @Test func newestFewSinceItWasTurnedOn() {
        let since = base
        let videos = [
            video("old00000001", published: since.addingTimeInterval(-60)),
            video("new00000001", published: since.addingTimeInterval(100)),
            video("new00000002", published: since.addingTimeInterval(400)),
            video("new00000003", published: since.addingTimeInterval(300)),
            video("new00000004", published: since.addingTimeInterval(200)),
            video("short000001", published: since.addingTimeInterval(500), seconds: 40),
            video("live0000001", published: since.addingTimeInterval(500), live: "is_live"),
            video("soon0000001", published: since.addingTimeInterval(500), live: "is_upcoming"),
            video("undated0001"),
            video("other000001", channel: "UCb", published: since.addingTimeInterval(500)),
            video("past0000001", channel: "UCc", published: since.addingTimeInterval(50), live: "wasLive"),
            // The same video twice (a channel's list and YouTube's Subscriptions).
            video("new00000002", published: since.addingTimeInterval(400)),
        ]
        let channels = ["UCa": since, "UCc": since]
        #expect(AutoDownload.newVideos(videos, channels: channels, known: []).map(\.id)
                == ["new00000002", "new00000003", "new00000004", "past0000001"])
        // One the phone already has (or deleted) isn't replaced by an older one.
        #expect(AutoDownload.newVideos(videos, channels: channels, known: ["new00000003"]).map(\.id)
                == ["new00000002", "new00000004", "past0000001"])
        #expect(AutoDownload.newVideos(videos, channels: [:], known: []).isEmpty)
    }

    @Test func watchedDownloadsGoAfterTheChosenTime() {
        func item(_ id: String, daysAgo: Double, watched: Bool, state: DownloadState = .downloaded) -> VideoItem {
            var local = LocalVideo(id: id, state: state, fileName: "\(id).mp4")
            local.updatedAt = base.addingTimeInterval(-daysAgo * 86_400)
            return VideoItem(video: video(id), sent: nil, local: local, watchedOnMac: watched)
        }
        let items = [item("aaaaaaaaaa1", daysAgo: 2, watched: true), item("aaaaaaaaaa2", daysAgo: 0.5, watched: true),
                     item("aaaaaaaaaa3", daysAgo: 40, watched: false), item("aaaaaaaaaa4", daysAgo: 10, watched: true),
                     item("aaaaaaaaaa5", daysAgo: 40, watched: true, state: .queued)]
        #expect(AutoDownload.expiredWatched(items, after: .never, now: base).isEmpty)
        #expect(AutoDownload.expiredWatched(items, after: .day, now: base).map(\.id) == ["aaaaaaaaaa1", "aaaaaaaaaa4"])
        #expect(AutoDownload.expiredWatched(items, after: .week, now: base).map(\.id) == ["aaaaaaaaaa4"])
        #expect(AutoDownload.expiredWatched(items, after: .month, now: base).isEmpty)
        #expect(WatchedCleanup.allCases.map(\.label) == ["Never", "1 day", "1 week", "1 month"])
    }
}

@MainActor
@Suite struct HomeSearchDownloadRepositoryTests {
    private func makeDemo(defaults: UserDefaults = freshDefaults(), directory: URL = temporaryDirectory(),
                          youtube: FakeYouTube = FakeYouTube()) -> Repository {
        Repository(config: nil, youtube: youtube, demo: true, defaults: defaults, directory: directory,
                   tokenStore: InMemoryTokenStore(), network: FixedNetwork(.wifi))
    }

    @Test func prefsKeepTheNewSettings() {
        let defaults = freshDefaults()
        let prefs = Prefs(defaults: defaults)
        #expect(prefs.deleteWatchedAfter == .never)
        #expect(prefs.autoDownloadChannels.isEmpty)
        prefs.deleteWatchedAfter = .week
        prefs.setAutoDownload("UCa", true, since: base)
        prefs.setAutoDownload("UCb", true, since: base)
        prefs.setAutoDownload("UCb", false)
        // Turning it on again keeps the first time (videos since then still count).
        prefs.setAutoDownload("UCa", true, since: base.addingTimeInterval(500))
        let again = Prefs(defaults: defaults)
        #expect(again.deleteWatchedAfter == .week)
        #expect(again.autoDownloadChannels == ["UCa": base])
    }

    @Test func aStreamedVideoStaysOnTheShelfAfterARelaunch() {
        let saved = ["part0000001": SavedPosition(positionMs: 120_000, durationMs: 600_000, video: video("part0000001")),
                     "nometa00001": SavedPosition(positionMs: 120_000, durationMs: 600_000),
                     "done0000001": SavedPosition(positionMs: 590_000, durationMs: 600_000, video: video("done0000001"))]
        let merged = Repository.mergeItems(sent: [], channels: [], local: [:], watchedHere: [], feeds: YouTubeFeeds(), searched: [], saved: saved)
        #expect(merged.order == ["part0000001"])
        let item = merged.items["part0000001"]
        #expect(item?.fromSearch == true && item?.saved?.positionMs == 120_000)
    }

    @Test func removingFromContinueWatchingForgetsThePlace() throws {
        let directory = temporaryDirectory()
        let repository = makeDemo(directory: directory)
        repository.start()
        let rick = try #require(repository.item("dQw4w9WgXcQ"))
        repository.savePosition(rick.id, positionMs: 60_000, durationMs: 212_000)
        #expect(repository.continueWatching.map(\.id) == ["dQw4w9WgXcQ"])
        // The video is kept with the place, for after a relaunch.
        #expect(PositionStore(directory: directory)["dQw4w9WgXcQ"]?.video?.title == rick.video.title)
        repository.removeFromContinueWatching(rick.id)
        #expect(repository.continueWatching.isEmpty)
        #expect(repository.item(rick.id)?.resumeSeconds == 0)
    }

    @Test func historyListsWhatYouWatchedWithItsPlaceAndDownload() throws {
        let directory = temporaryDirectory()
        let repository = makeDemo(directory: directory)
        repository.start()
        let rick = try #require(repository.item("dQw4w9WgXcQ"))
        let other = try #require(repository.everything.first { $0.id != rick.id && $0.local == nil })
        repository.recordHistory(rick.video)
        repository.recordHistory(other.video)
        repository.savePosition(other.id, positionMs: 60_000, durationMs: 600_000)
        #expect(repository.history.map(\.id) == [other.id, rick.id])
        // Its place shows (the progress bar), as in the other lists.
        #expect(repository.history.first?.saved?.positionMs == 60_000)
        repository.recordHistory(rick.video)
        #expect(repository.history.map(\.id) == [rick.id, other.id])
        repository.removeFromHistory(other.id)
        #expect(repository.history.map(\.id) == [rick.id])
        // Kept on the phone, and the Video with it.
        #expect(WatchHistory(directory: directory).entries.map(\.video.id) == [rick.id])
        repository.clearHistory()
        #expect(repository.history.isEmpty)
    }

    @Test func aVideoOnlyInHistoryStaysListed() {
        let watched = video("found000001")
        let merged = Repository.mergeItems(sent: [], channels: [], local: [:], watchedHere: [], feeds: YouTubeFeeds(), searched: [],
                                           history: [watched])
        #expect(merged.order == ["found000001"])
        // Kept out of Home and the other lists, like a search result.
        #expect(merged.items["found000001"]?.fromSearch == true)
    }

    @Test func filteredSearchesListYouTubesResultsPage() async throws {
        let youtube = FakeYouTube()
        let filters = SearchFilters(uploadDate: .thisWeek, sort: .uploadDate)
        let url = filters.resultsURL(for: "cats")
        youtube.setFlat(url, #"{"entries":[{"id":"cat00000001","title":"Cat","channel_id":"UCcat","channel":"Cats","duration":300}]}"#)
        let repository = makeDemo(youtube: youtube)
        let ids = try await repository.searchYouTube("cats", filters: filters)
        #expect(ids == ["cat00000001"])
        #expect(youtube.flatURLs == [url])
        #expect(repository.item("cat00000001")?.fromSearch == true)
        #expect(repository.prefs.recentSearches == ["cats"])
    }

    @Test func newVideosFromAChannelSetToDownloadAutomaticallyAreQueued() async throws {
        let defaults = freshDefaults()
        let rick = "UCuAXFkgsw1L7xaCfnd5JJOw"
        // Turned on before the samples' dates, so all of them are new.
        Prefs(defaults: defaults).setAutoDownload(rick, true, since: .distantPast)
        let repository = makeDemo(defaults: defaults)
        #expect(repository.isAutoDownloading(rick))
        repository.start()
        // Rick's newest three; the oldest isn't fetched.
        for id in ["dQw4w9WgXcQ", "lYBUbBu4W08", "yPYZpwSpKmA"] {
            #expect(repository.local[id] != nil, "\(id) queued")
        }
        #expect(repository.local["AC3Ejf7vPEY"] == nil)
        await repository.downloads.waitUntilIdle()
        repository.setAutoDownload(rick, false)
        #expect(!repository.isAutoDownloading(rick))
    }

    @Test func theCleanUpDeletesOnlyOldWatchedDownloads() async throws {
        let repository = makeDemo()
        repository.start()
        let id = "jNQXAC9IVRw"
        #expect(await eventually { repository.item(id)?.state == .downloaded })
        repository.setWatched(id, true)
        repository.prefs.deleteWatchedAfter = .day
        #expect(repository.cleanUpWatchedDownloads() == 0)
        #expect(repository.cleanUpWatchedDownloads(keeping: [id], now: .now.addingTimeInterval(2 * 86_400)) == 0)
        #expect(repository.cleanUpWatchedDownloads(now: .now.addingTimeInterval(2 * 86_400)) == 1)
        // Still listed, no longer downloaded.
        #expect(repository.item(id) != nil)
        #expect(repository.item(id)?.state == nil)
    }
}

@MainActor
@Suite struct StandaloneAutoDownloadTests {
    @Test func aFollowedChannelsNewVideosAreQueuedOnTheirOwn() async throws {
        let setup = try StandaloneRepositoryTests.make()
        let repository = setup.repository
        repository.chooseStandalone()
        repository.start()
        let channel = StandaloneRepositoryTests.channelId
        // Turned on before the fixtures' dates: all their videos count as new.
        repository.prefs.setAutoDownload(channel, true, since: .distantPast)
        let engine = try #require(repository.standalone)
        _ = try await engine.addChannel(input: "@TestChannel")
        #expect(await eventually { repository.channel(channel)?.recent.count == 3 })
        // Queued like a tap on Download (the network is off here, so they wait), the past stream too.
        #expect(await eventually { Set(repository.downloads.queuedIds) == ["vid00000001", "str00000001", "vid00000002"] })
        #expect(repository.local["vid00000001"]?.requestedAt == nil)
        #expect(setup.server.firebaseRequests.isEmpty)
    }
}
