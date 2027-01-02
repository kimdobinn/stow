import Foundation
import Testing
@testable import StowKit

@MainActor
@Suite struct RepositoryMergeTests {
    private func video(_ id: String, channel: String = "UCa", days: Double? = nil, seconds: Int? = nil) -> Video {
        Video(id: id, channelId: channel, channelTitle: channel, title: id,
              publishedAt: days.map { Date(timeIntervalSince1970: 1_800_000_000 - $0 * 86_400) },
              thumbnailURL: nil, isMembersOnly: false, durationSeconds: seconds)
    }

    @Test func laterSourcesWinAndFeedsLendTheirLengths() {
        let feeds = YouTubeFeeds(recommended: [video("rec00000001", seconds: 300), video("both0000001", seconds: 600)],
                                 subscriptions: [video("sub00000001", seconds: 400), video("rec00000001", seconds: 300)])
        let channels = [Channel(id: "UCa", title: "A", handle: nil, avatarURL: nil, order: 0, recent: [
            video("both0000001", days: 1), video("chan0000001", days: 2),
        ])]
        let local = ["chan0000001": LocalVideo(id: "chan0000001", state: .downloaded, fileName: "chan0000001.mp4")]
        let merged = Repository.mergeItems(channels: channels, local: local, watchedHere: ["sub00000001", "both0000001"],
                                           feeds: feeds, searched: [video("found000001"), video("rec00000001")])
        #expect(merged.order == ["rec00000001", "both0000001", "sub00000001", "found000001", "chan0000001"])
        let items = merged.items
        #expect(items["rec00000001"]?.onlyInYouTubeFeeds == true)
        #expect(items["rec00000001"]?.fromSearch == false)
        #expect(items["found000001"]?.fromSearch == true && items["found000001"]?.onlyInYouTubeFeeds == true)
        #expect(items["sub00000001"]?.watched == true)
        // The channel's copy takes over the feed's, keeping its length.
        let both = items["both0000001"]
        #expect(both?.onlyInYouTubeFeeds == false)
        #expect(both?.video.durationSeconds == 600)
        #expect(both?.watched == true)
        #expect(items["chan0000001"]?.isPlayable == true)
    }

    @Test func aDownloadThatDoesntKnowItsVideoIsStillListed() {
        let local = ["old00000001": LocalVideo(id: "old00000001", state: .downloaded, fileName: "old00000001.mp4"),
                     "gone0000001": LocalVideo(id: "gone0000001", state: .deleted)]
        let merged = Repository.mergeItems(channels: [], local: local, watchedHere: [], feeds: YouTubeFeeds(), searched: [])
        #expect(merged.order == ["old00000001"])
        #expect(merged.items["old00000001"]?.video.title == "Downloaded video")
        #expect(merged.items["old00000001"]?.isPlayable == true)
    }

    @Test func shortsGoUnlessDownloaded() {
        let feeds = YouTubeFeeds(recommended: [video("short000001", seconds: 30), video("short000002", seconds: 45)])
        let local = ["short000002": LocalVideo(id: "short000002", state: .downloaded, fileName: "short000002.mp4")]
        let merged = Repository.mergeItems(channels: [], local: local, watchedHere: [], feeds: feeds, searched: [])
        #expect(merged.order == ["short000002"])
        #expect(Set(merged.items.keys) == ["short000002"])
    }

    @Test func aStreamedVideoResumesAndShowsHowFarYouGot() {
        let feeds = YouTubeFeeds(recommended: [video("stream00001", seconds: 600), video("downld00001", seconds: 600)])
        let local = ["downld00001": LocalVideo(id: "downld00001", state: .downloaded, fileName: "d.mp4", durationMs: 600_000, positionMs: 300_000)]
        let saved = ["stream00001": SavedPosition(positionMs: 150_000, durationMs: 600_000),
                     "downld00001": SavedPosition(positionMs: 10_000, durationMs: 600_000)]
        let items = Repository.mergeItems(channels: [], local: local, watchedHere: [], feeds: feeds, searched: [], saved: saved).items
        #expect(items["stream00001"]?.resumeSeconds == 150)
        #expect(items["stream00001"]?.progress == 0.25)
        // A download's own place wins.
        #expect(items["downld00001"]?.resumeSeconds == 300)
        #expect(items["downld00001"]?.progress == 0.5)
    }
}

@MainActor
@Suite struct RepositoryDemoTests {
    private func makeDemo(youtube: FakeYouTube = FakeYouTube(), network: FixedNetwork = FixedNetwork(.wifi)) -> (Repository, FakeYouTube) {
        let repository = Repository(youtube: youtube, demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                                    network: network)
        return (repository, youtube)
    }

    @Test func showsTheSamplesAndDownloadsOne() async throws {
        let (repository, youtube) = makeDemo()
        repository.start()
        #expect(repository.channels.map(\.title) == ["jawed", "Rick Astley"])
        #expect(repository.recommended.map(\.id) == ["qrmxD0oQT94", "9bZkp7q19f0", "kJQP7kiw5Fk", "JGwWNGJdvx8"])
        // Home's list leaves out what's only in YouTube's feeds; Subscriptions mixes both.
        #expect(!repository.feed.contains { $0.onlyInYouTubeFeeds })
        #expect(repository.feed.first?.id == "jNQXAC9IVRw")
        #expect(repository.subscriptionsFeed.map(\.id).contains("OPf0YbXqDm0"))
        // Rick's "Together Forever" is in the channel and the feed: the channel's copy, with the feed's length.
        #expect(repository.item("yPYZpwSpKmA")?.onlyInYouTubeFeeds == false)
        #expect(repository.item("yPYZpwSpKmA")?.video.durationSeconds == 211)
        #expect(repository.item("yPYZpwSpKmA")?.watched == true)
        #expect(repository.subscribedChannels.map(\.id).contains("UCdKDCoP9NM48pyhcKeVB7cQ"))
        #expect(repository.knownChannels.first?.id == "UC4QobU6STFB0P71PMvOGN5A")

        // One downloads right away.
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })
        #expect(youtube.downloadCalls == ["jNQXAC9IVRw"])
        let file = try #require(repository.fileURL(for: "jNQXAC9IVRw"))
        #expect(file.deletingLastPathComponent().lastPathComponent == "Downloads")
        #expect(repository.local["jNQXAC9IVRw"]?.progress == 100)
        #expect(repository.local["jNQXAC9IVRw"]?.sizeBytes ?? 0 > 0)
        #expect(repository.downloadIds() == ["jNQXAC9IVRw"])

        repository.deleteDownload("jNQXAC9IVRw")
        #expect(repository.item("jNQXAC9IVRw")?.state == nil)
        #expect(repository.fileURL(for: "jNQXAC9IVRw") == nil)
        #expect(!FileManager.default.fileExists(atPath: file.path))
    }

    @Test func downloadingAFeedVideo() async {
        let (repository, youtube) = makeDemo()
        repository.start()
        _ = await eventually { repository.downloads.activeId == nil && repository.downloads.queuedIds.isEmpty }
        let item = try! #require(repository.item("9bZkp7q19f0"))
        repository.download(item)
        #expect(await eventually { repository.item("9bZkp7q19f0")?.isPlayable == true })
        #expect(youtube.downloadCalls.contains("9bZkp7q19f0"))
        // Already downloaded: nothing more to do.
        repository.download(repository.item("9bZkp7q19f0")!)
        #expect(youtube.downloadCalls.filter { $0 == "9bZkp7q19f0" }.count == 1)
    }

    @Test func watchedIsKeptOnThePhone() {
        let (repository, _) = makeDemo()
        repository.start()
        repository.setWatched("kJQP7kiw5Fk", true)
        #expect(repository.item("kJQP7kiw5Fk")?.watched == true)
        #expect(repository.prefs.watchedHere.contains("kJQP7kiw5Fk"))
        repository.setWatched("jNQXAC9IVRw", true)
        #expect(repository.item("jNQXAC9IVRw")?.watched == true)
        #expect(repository.item("jNQXAC9IVRw")?.progress == 1)
        #expect(repository.stats.today().finished == 2)
        repository.setWatched("jNQXAC9IVRw", false)
        #expect(repository.item("jNQXAC9IVRw")?.watched == false)
    }

    @Test func searchResultsStayOutOfTheOtherLists() async throws {
        let youtube = FakeYouTube()
        youtube.searchJSON = #"{"entries":[{"id":"n61ULEU7CO0","title":"Best of lofi","channel":"Lofi Girl","channel_id":"UCSJ4gkVC6NrvII8umztf0Ow","duration":22258}]}"#
        let (repository, _) = makeDemo(youtube: youtube)
        repository.start()
        #expect(try await repository.searchYouTube("lofi") == ["n61ULEU7CO0"])
        #expect(repository.prefs.recentSearches == ["lofi"])
        #expect(repository.item("n61ULEU7CO0")?.fromSearch == true)
        #expect(!repository.everything.contains { $0.id == "n61ULEU7CO0" })
        #expect(!repository.feed.contains { $0.id == "n61ULEU7CO0" })
        #expect(repository.channelVideos("UCSJ4gkVC6NrvII8umztf0Ow").map(\.id) == ["n61ULEU7CO0"])
    }

    @Test func channelPagesLoadOnceInHalfAnHour() async throws {
        let youtube = FakeYouTube()
        youtube.channelJSON["UCOxqgCwgOqC2lMqC5PYz_Dg/videos"] = """
            {"channel":"Chillhop Music","channel_id":"UCOxqgCwgOqC2lMqC5PYz_Dg",
             "thumbnails":[{"url":"https://yt3.example/avatar","id":"avatar_uncropped"}],
             "entries":[{"id":"AodSJJ-ZvuI","title":"Chillhop Sanctuary","duration":7249},{"id":"shortshort1","duration":20}]}
            """
        youtube.channelJSON["UCOxqgCwgOqC2lMqC5PYz_Dg/streams"] = """
            {"channel":"Chillhop Music","channel_id":"UCOxqgCwgOqC2lMqC5PYz_Dg",
             "entries":[{"id":"stream00001","title":"Live radio","live_status":"is_live"},{"id":"stream00002","title":"Last week","live_status":"was_live","duration":9000}]}
            """
        let (repository, _) = makeDemo(youtube: youtube)
        repository.start()
        try await repository.loadChannelPage("UCOxqgCwgOqC2lMqC5PYz_Dg")
        let page = try #require(repository.channelPages["UCOxqgCwgOqC2lMqC5PYz_Dg"])
        #expect(page.title == "Chillhop Music")
        #expect(page.avatarURL == "https://yt3.example/avatar")
        #expect(page.videoIds == ["AodSJJ-ZvuI"])
        #expect(page.streamIds == ["stream00002"])
        #expect(repository.channelVideos("UCOxqgCwgOqC2lMqC5PYz_Dg").map(\.id) == ["AodSJJ-ZvuI", "stream00002"])
        #expect(repository.avatars["UCOxqgCwgOqC2lMqC5PYz_Dg"] == "https://yt3.example/avatar")
        #expect(repository.channelTitle("UCOxqgCwgOqC2lMqC5PYz_Dg") == "Chillhop Music")
        // A channel without live streams still loads its videos.
        youtube.channelJSON["UCOxqgCwgOqC2lMqC5PYz_Dg/streams"] = nil
        youtube.channelJSON["UCnostreams/videos"] = #"{"channel":"Quiet","channel_id":"UCnostreams","entries":[{"id":"quiet000001","title":"Q","duration":600}]}"#
        try await repository.loadChannelPage("UCnostreams")
        #expect(repository.channelPages["UCnostreams"]?.streamIds == [])
    }

    @Test func groupsEditLocallyInDemoMode() {
        let (repository, _) = makeDemo()
        repository.start()
        let music = repository.createGroup(" Music ", with: GroupChannel(id: "UCuAXFkgsw1L7xaCfnd5JJOw", title: "Rick Astley"))
        let other = repository.createGroup("Other")
        #expect(repository.groups.map(\.name) == ["Music", "Other"])
        repository.moveGroup(other.id, by: -1)
        #expect(repository.groups.map(\.id) == [other.id, music.id])
        repository.setInGroup(other.id, channel: GroupChannel(id: "UC4QobU6STFB0P71PMvOGN5A", title: "jawed"), included: true)
        repository.renameGroup(other.id, to: "Firsts")
        #expect(repository.groups.first?.name == "Firsts")
        #expect(repository.groupVideos(repository.groups[0]).map(\.id) == ["jNQXAC9IVRw"])
        #expect(repository.groupVideos(repository.groups[1]).first?.video.channelId == "UCuAXFkgsw1L7xaCfnd5JJOw")
        repository.deleteGroup(other.id)
        #expect(repository.groups.map(\.id) == [music.id])
    }

    @Test func pullToRefreshAnswersInDemoMode() async {
        let (repository, _) = makeDemo()
        repository.start()
        #expect(await repository.pullToRefresh() == .done)
    }

    @Test func commentsAreSavedForOffline() async throws {
        let youtube = FakeYouTube()
        youtube.commentsJSON = #"{"formats":[1],"comment_count":2,"comments":[{"id":"a","parent":"root","text":"Hi","author":"@a"}]}"#
        let (repository, _) = makeDemo(youtube: youtube)
        let video = DemoData.downloaded()
        #expect(try await repository.comments(video).threads.map(\.text) == ["Hi"])
        youtube.commentsJSON = #"{"comments":[]}"#
        // The saved copy, unless asked for fresh ones.
        #expect(try await repository.comments(video).threads.count == 1)
        #expect(try await repository.comments(video, fresh: true).threads.isEmpty)
    }
}

@MainActor
@Suite struct DownloadManagerTests {
    private func makeDemo(_ youtube: FakeYouTube, network: FixedNetwork) -> Repository {
        let repository = Repository(youtube: youtube, demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                                    network: network)
        repository.downloads.retryDelay = { _ in 0 }
        return repository
    }

    @Test func retriesThreeTimesThenFails() async {
        let youtube = FakeYouTube()
        youtube.failures = 10
        let repository = makeDemo(youtube, network: FixedNetwork(.wifi))
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .failed })
        #expect(youtube.downloadCalls.count == 4)
        #expect(repository.item("jNQXAC9IVRw")?.local?.error == "ERROR: HTTP Error 403: Forbidden")
        #expect(repository.downloads.queuedIds.isEmpty)
        // Retrying asks again from scratch.
        youtube.failures = 0
        repository.retry("jNQXAC9IVRw")
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })
        #expect(repository.item("jNQXAC9IVRw")?.local?.error == nil)
    }

    @Test func aFailureThatRecoversDownloads() async {
        let youtube = FakeYouTube()
        youtube.failures = 2
        let repository = makeDemo(youtube, network: FixedNetwork(.wifi))
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })
        #expect(youtube.downloadCalls.count == 3)
    }

    @Test func waitsForWiFiUnlessAllowed() async {
        let youtube = FakeYouTube()
        let network = FixedNetwork(.cellular)
        let repository = makeDemo(youtube, network: network)
        repository.start()
        try? await Task.sleep(for: .milliseconds(100))
        #expect(youtube.downloadCalls.isEmpty)
        #expect(repository.item("jNQXAC9IVRw")?.state == .queued)
        #expect(repository.downloads.isWaitingForNetwork)
        network.status = .wifi
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })

        // Mobile data allowed: goes right away.
        let other = makeDemo(FakeYouTube(), network: FixedNetwork(.cellular))
        other.setWifiOnly(false)
        other.start()
        #expect(await eventually { other.item("jNQXAC9IVRw")?.isPlayable == true })
    }

    @Test func leavingWiFiPausesAndComesBack() async {
        let youtube = FakeYouTube()
        youtube.holdDownloads = true
        let network = FixedNetwork(.wifi)
        let repository = makeDemo(youtube, network: network)
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .downloading })
        #expect(await eventually { repository.local["jNQXAC9IVRw"]?.progress == 50 })
        network.status = .cellular
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .queued })
        #expect(youtube.cancelCalls == ["jNQXAC9IVRw"])
        // Paused isn't failed: no error, and it resumes.
        #expect(repository.item("jNQXAC9IVRw")?.local?.error == nil)
        youtube.release()
        network.status = .wifi
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })
        #expect(youtube.downloadCalls == ["jNQXAC9IVRw", "jNQXAC9IVRw"])
    }

    @Test func deletingStopsADownload() async {
        let youtube = FakeYouTube()
        youtube.holdDownloads = true
        let repository = makeDemo(youtube, network: FixedNetwork(.wifi))
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .downloading })
        repository.deleteDownload("jNQXAC9IVRw")
        #expect(await eventually { repository.downloads.activeId == nil })
        #expect(repository.local["jNQXAC9IVRw"]?.state == .deleted)
        #expect(repository.downloads.queuedIds.isEmpty)
        youtube.release()
    }

    @Test func suspendingStopsUntilResumed() async {
        let youtube = FakeYouTube()
        youtube.holdDownloads = true
        let repository = makeDemo(youtube, network: FixedNetwork(.wifi))
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .downloading })
        let parts = repository.local.partsDirectory(for: "jNQXAC9IVRw")
        try? FileManager.default.createDirectory(at: parts, withIntermediateDirectories: true)
        repository.downloads.suspend()
        #expect(repository.downloads.hold == .suspended)
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .queued })
        // Not a failure, and what was downloaded stays for the next try.
        #expect(repository.item("jNQXAC9IVRw")?.local?.error == nil)
        #expect(FileManager.default.fileExists(atPath: parts.path))
        youtube.release()
        try? await Task.sleep(for: .milliseconds(50))
        #expect(youtube.downloadCalls.count == 1)
        repository.downloads.resume()
        #expect(repository.downloads.hold == .none)
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.isPlayable == true })
    }

    @Test func deletingDropsThePartialDownload() async {
        let youtube = FakeYouTube()
        youtube.holdDownloads = true
        let repository = makeDemo(youtube, network: FixedNetwork(.wifi))
        repository.start()
        #expect(await eventually { repository.item("jNQXAC9IVRw")?.state == .downloading })
        let parts = repository.local.partsDirectory(for: "jNQXAC9IVRw")
        try? FileManager.default.createDirectory(at: parts, withIntermediateDirectories: true)
        repository.deleteDownload("jNQXAC9IVRw")
        // The tool may still write until it notices: the folder goes again once it has stopped.
        try? FileManager.default.createDirectory(at: parts, withIntermediateDirectories: true)
        youtube.release()
        #expect(await eventually { repository.downloads.activeId == nil })
        #expect(!FileManager.default.fileExists(atPath: parts.path))
    }

    @Test func saysWhyDownloadsWait() async {
        let network = FixedNetwork(.offline)
        let repository = makeDemo(FakeYouTube(), network: network)
        #expect(repository.downloads.hold == .noConnection)
        network.status = .cellular
        #expect(repository.downloads.hold == .waitingForWiFi)
        repository.setWifiOnly(false)
        #expect(repository.downloads.hold == .none)
    }

    @Test func theQueueSurvivesARelaunch() async {
        let directory = temporaryDirectory()
        let defaults = freshDefaults()
        let youtube = FakeYouTube()
        let first = Repository(youtube: youtube, demo: true, defaults: defaults, directory: directory,
                               network: FixedNetwork(.offline))
        first.start()
        #expect(first.downloads.queuedIds == ["jNQXAC9IVRw"])
        let again = Repository(youtube: youtube, demo: true, defaults: defaults, directory: directory,
                               network: FixedNetwork(.wifi))
        #expect(again.downloads.queuedIds == ["jNQXAC9IVRw"])
        again.start()
        #expect(await eventually { again.item("jNQXAC9IVRw")?.isPlayable == true })
    }
}
