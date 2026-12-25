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
        VideoItem(video: video(id, seconds: seconds, live: live), local: nil, watched: watched,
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
        let item = VideoItem(video: video("down0000001"), local: local, watched: false,
                             saved: SavedPosition(positionMs: 5_000, durationMs: 600_000))
        #expect(ContinueWatching.shelf([item]).map(\.id) == ["down0000001"])
        local.positionMs = 0
        #expect(ContinueWatching.shelf([VideoItem(video: video("down0000001"), local: local, watched: false)]).isEmpty)
    }

    @Test func atMostTen() {
        let items = (0..<14).map { streamed(String(format: "vid%08d", $0), at: 100_000, of: 600_000, minutesAgo: Double($0)) }
        let shelf = ContinueWatching.shelf(items)
        #expect(shelf.count == 10)
        #expect(shelf.first?.id == "vid00000000")
    }
}

@Suite struct WatchedCleanupTests {
    @Test func watchedDownloadsGoAfterTheChosenTime() {
        func item(_ id: String, daysAgo: Double, watched: Bool, state: DownloadState = .downloaded) -> VideoItem {
            var local = LocalVideo(id: id, state: state, fileName: "\(id).mp4")
            local.updatedAt = base.addingTimeInterval(-daysAgo * 86_400)
            return VideoItem(video: video(id), local: local, watched: watched)
        }
        let items = [item("aaaaaaaaaa1", daysAgo: 2, watched: true), item("aaaaaaaaaa2", daysAgo: 0.5, watched: true),
                     item("aaaaaaaaaa3", daysAgo: 40, watched: false), item("aaaaaaaaaa4", daysAgo: 10, watched: true),
                     item("aaaaaaaaaa5", daysAgo: 40, watched: true, state: .queued)]
        #expect(WatchedCleanup.never.expired(items, now: base).isEmpty)
        #expect(WatchedCleanup.day.expired(items, now: base).map(\.id) == ["aaaaaaaaaa1", "aaaaaaaaaa4"])
        #expect(WatchedCleanup.week.expired(items, now: base).map(\.id) == ["aaaaaaaaaa4"])
        #expect(WatchedCleanup.month.expired(items, now: base).isEmpty)
        #expect(WatchedCleanup.allCases.map(\.label) == ["Never", "1 day", "1 week", "1 month"])
    }
}

@MainActor
@Suite struct HomeSearchDownloadRepositoryTests {
    private func makeDemo(defaults: UserDefaults = freshDefaults(), directory: URL = temporaryDirectory(),
                          youtube: FakeYouTube = FakeYouTube()) -> Repository {
        Repository(youtube: youtube, demo: true, defaults: defaults, directory: directory,
                   network: FixedNetwork(.wifi))
    }

    @Test func prefsKeepTheCleanUp() {
        let defaults = freshDefaults()
        let prefs = Prefs(defaults: defaults)
        #expect(prefs.deleteWatchedAfter == .never)
        prefs.deleteWatchedAfter = .week
        let again = Prefs(defaults: defaults)
        #expect(again.deleteWatchedAfter == .week)
    }

    @Test func aStreamedVideoStaysOnTheShelfAfterARelaunch() {
        let saved = ["part0000001": SavedPosition(positionMs: 120_000, durationMs: 600_000, video: video("part0000001")),
                     "nometa00001": SavedPosition(positionMs: 120_000, durationMs: 600_000),
                     "done0000001": SavedPosition(positionMs: 590_000, durationMs: 600_000, video: video("done0000001"))]
        let merged = Repository.mergeItems(channels: [], local: [:], watchedHere: [], feeds: YouTubeFeeds(), searched: [], saved: saved)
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
        let merged = Repository.mergeItems(channels: [], local: [:], watchedHere: [], feeds: YouTubeFeeds(), searched: [],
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
