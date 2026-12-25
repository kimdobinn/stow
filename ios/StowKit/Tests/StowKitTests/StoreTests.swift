import Foundation
import Testing
@testable import StowKit

@MainActor
@Suite struct PrefsTests {
    @Test func recentSearchesAreLatestFirstWithoutRepeats() {
        let defaults = freshDefaults()
        let prefs = Prefs(defaults: defaults)
        prefs.addRecentSearch("  lofi  ")
        prefs.addRecentSearch("rick astley")
        prefs.addRecentSearch("LOFI")
        // The same search in other letters moves to the top, as typed the last time.
        #expect(prefs.recentSearches == ["LOFI", "rick astley"])
        prefs.addRecentSearch("   ")
        prefs.addRecentSearch("two\nlines")
        #expect(prefs.recentSearches == ["two lines", "LOFI", "rick astley"])
        prefs.removeRecentSearch("LOFI")
        #expect(prefs.recentSearches == ["two lines", "rick astley"])
        // Kept across launches.
        #expect(Prefs(defaults: defaults).recentSearches == ["two lines", "rick astley"])
    }

    @Test func atMostTwentyRecentSearches() {
        let prefs = Prefs(defaults: freshDefaults())
        for n in 1...25 { prefs.addRecentSearch("search \(n)") }
        #expect(prefs.recentSearches.count == 20)
        #expect(prefs.recentSearches.first == "search 25")
        #expect(prefs.recentSearches.last == "search 6")
    }

    @Test func defaultsAndPersistence() {
        let defaults = freshDefaults()
        let prefs = Prefs(defaults: defaults)
        #expect(prefs.wifiOnly)
        #expect(prefs.downloadQuality == .p1080)
        #expect(prefs.theme == .system)
        #expect(!prefs.autoplay && !prefs.calm && !prefs.grayscale)
        #expect(prefs.playbackSpeed == 1)
        prefs.setWifiOnly(false)
        prefs.downloadQuality = .p720
        prefs.theme = .paper
        prefs.calm = true
        prefs.playbackSpeed = 1.5
        prefs.downloadSort = .longest
        prefs.setWatchedHere("aaaaaaaaaaa", true)
        let again = Prefs(defaults: defaults)
        #expect(!again.wifiOnly)
        #expect(again.downloadQuality == .p720)
        #expect(again.theme == .paper)
        #expect(again.calm)
        #expect(again.playbackSpeed == 1.5)
        #expect(again.downloadSort == .longest)
        #expect(again.watchedHere == ["aaaaaaaaaaa"])
    }

    @Test func qualitiesThisBuildCantDownloadFallBack() {
        let defaults = freshDefaults()
        defaults.set("best", forKey: "downloadQuality")
        #expect(Prefs(defaults: defaults).downloadQuality == .p1080)
        let prefs = Prefs(defaults: defaults)
        prefs.downloadQuality = .p1440
        #expect(prefs.downloadQuality == .p1080)
    }

    @Test func olderVersionsSettingsGo() {
        let defaults = freshDefaults()
        defaults.set("mac", forKey: "appMode")
        defaults.set(["UCa": 1.0], forKey: "autoDownloadChannels")
        defaults.set("stow-test", forKey: "pairedProject")
        defaults.set("a2V5", forKey: "pairingKey")
        let prefs = Prefs(defaults: defaults)
        #expect(defaults.object(forKey: "appMode") == nil)
        #expect(defaults.object(forKey: "autoDownloadChannels") == nil)
        // The pairing stays until the Mac's channels are copied (MacHandover).
        #expect(prefs.macPairing == "stow-test")
        prefs.clearMacPairing()
        #expect(prefs.macPairing == nil)
        #expect(defaults.object(forKey: "pairingKey") == nil)
    }

    @Test func demoModeFromTheArgumentOrAFile() throws {
        let directory = temporaryDirectory()
        #expect(!Demo.isEnabled(arguments: ["Stow"], directory: directory))
        #expect(Demo.isEnabled(arguments: ["Stow", "-demo"], directory: directory))
        try Data().write(to: directory.appending(path: "demo"))
        #expect(Demo.isEnabled(arguments: ["Stow"], directory: directory))
    }
}

@MainActor
@Suite struct LocalStoreTests {
    @Test func keepsStateAcrossLaunchesWithRelativeFileNames() throws {
        let directory = temporaryDirectory()
        let store = LocalStore(directory: directory)
        store.update("aaaaaaaaaaa") { _ in LocalVideo(id: "aaaaaaaaaaa", state: .downloaded, fileName: "aaaaaaaaaaa.mp4", sizeBytes: 10,
                                                      durationMs: 5000, positionMs: 1000, sentAt: Date(timeIntervalSince1970: 100)) }
        try Data("x".utf8).write(to: store.downloadsDirectory.appending(path: "aaaaaaaaaaa.mp4"))
        let again = LocalStore(directory: directory)
        #expect(again["aaaaaaaaaaa"]?.state == .downloaded)
        #expect(again["aaaaaaaaaaa"]?.sentAt == Date(timeIntervalSince1970: 100))
        #expect(again.fileURL(for: "aaaaaaaaaaa")?.lastPathComponent == "aaaaaaaaaaa.mp4")
        #expect(again.storageUsedBytes() == 1)
        let excluded = try again.downloadsDirectory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
        #expect(excluded == true)
        again.deleteFiles(for: "aaaaaaaaaaa")
        #expect(again.fileURL(for: "aaaaaaaaaaa") == nil)
        again.update("aaaaaaaaaaa") { _ in nil }
        #expect(LocalStore(directory: directory).videos.isEmpty)
    }
}

@MainActor
@Suite struct PlaylistAndStatsTests {
    @Test func playlists() {
        let directory = temporaryDirectory()
        let store = PlaylistStore(directory: directory)
        let first = store.create("  ", firstVideo: "a")
        #expect(first.name == "Playlist")
        let second = store.create("Talks")
        #expect(store.playlists.map(\.id) == [second.id, first.id])
        store.add(first.id, videoId: "b")
        store.add(first.id, videoId: "c")
        store.add(first.id, videoId: "b")
        #expect(store.playlist(first.id)?.videoIds == ["a", "b", "c"])
        store.move(first.id, videoId: "c", by: -1)
        store.move(first.id, videoId: "a", by: -1)
        #expect(store.playlist(first.id)?.videoIds == ["a", "c", "b"])
        store.remove(first.id, videoId: "a")
        store.rename(second.id, to: "  Lectures ")
        #expect(PlaylistStore(directory: directory).playlists.map(\.name) == ["Lectures", "Playlist"])
        #expect(PlaylistStore(directory: directory).playlist(first.id)?.videoIds == ["c", "b"])
        store.delete(second.id)
        #expect(store.playlists.count == 1)
    }

    @Test func watchStatsByDayAndChannel() {
        let directory = temporaryDirectory()
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let today = Date(timeIntervalSince1970: 1_795_770_000)
        let stats = WatchStats(directory: directory, calendar: calendar, now: { today })
        stats.addSeconds("UCa", 20)
        stats.addSeconds("UCb", 15)
        stats.addFinished("UCa")
        #expect(stats.today().seconds == 35)
        #expect(stats.today().key == "2026-11-27")
        #expect(stats.today().finishedByChannel == ["UCa": 1])
        let week = stats.week()
        #expect(week.count == 7)
        #expect(week.last?.key == "2026-11-27")
        #expect(week.first?.key == "2026-11-21")
        // Saved: a finished video writes at once.
        let again = WatchStats(directory: directory, calendar: calendar, now: { today })
        #expect(again.today().seconds == 35)
    }
}

/// Picking up where you left off: streamed videos keep their place too.
@MainActor
@Suite struct PositionStoreTests {
    @Test func aPositionSurvivesTheAppClosing() {
        let directory = temporaryDirectory()
        PositionStore(directory: directory).save("abc", positionMs: 61_000, durationMs: 600_000)
        let reopened = PositionStore(directory: directory)
        #expect(reopened["abc"]?.positionMs == 61_000)
        #expect(reopened["abc"]?.durationMs == 600_000)
    }

    @Test func anUnknownLengthKeepsTheOneKnownBefore() {
        let store = PositionStore(directory: temporaryDirectory())
        store.save("abc", positionMs: 10_000, durationMs: 600_000)
        store.save("abc", positionMs: 20_000, durationMs: 0) // the next stream hasn't loaded its length yet
        #expect(store["abc"]?.durationMs == 600_000)
        store.remove("abc")
        #expect(store["abc"] == nil)
    }

    @Test func nearTheEndStartsOver() {
        #expect(SavedPosition.resumeSeconds(positionMs: 61_000, durationMs: 600_000) == 61)
        #expect(SavedPosition.resumeSeconds(positionMs: 580_000, durationMs: 600_000) == 0) // the last 5 %
        #expect(SavedPosition.resumeSeconds(positionMs: 30_000, durationMs: 0) == 30) // length not known
        #expect(SavedPosition.resumeSeconds(positionMs: 0, durationMs: 600_000) == 0)
    }

    @Test func onlyTheMostRecentAreKept() {
        var many: [String: SavedPosition] = [:]
        for n in 0...PositionStore.limit { many["v\(n)"] = SavedPosition(positionMs: 1, durationMs: 2, updatedAt: Date(timeIntervalSince1970: Double(n))) }
        let kept = PositionStore.trim(many)
        #expect(kept.count == PositionStore.limit)
        #expect(kept["v0"] == nil) // the oldest goes
    }
}

/// The You tab's History: what you watched, the latest first.
@MainActor
@Suite struct WatchHistoryTests {
    private func video(_ id: String) -> Video {
        Video(id: id, channelId: "UCa", channelTitle: "A", title: "Video \(id)", publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
    }

    private func at(_ seconds: Double) -> Date { Date(timeIntervalSince1970: 1_800_000_000 + seconds) }

    @Test func watchingAgainMovesItToTheTop() {
        let history = WatchHistory(directory: temporaryDirectory())
        history.record(video("aaaaaaaaaa1"), at: at(1))
        history.record(video("aaaaaaaaaa2"), at: at(2))
        history.record(video("aaaaaaaaaa3"), at: at(3))
        #expect(history.entries.map(\.video.id) == ["aaaaaaaaaa3", "aaaaaaaaaa2", "aaaaaaaaaa1"])
        history.record(video("aaaaaaaaaa1"), at: at(4))
        // Once each, with the new time.
        #expect(history.entries.map(\.video.id) == ["aaaaaaaaaa1", "aaaaaaaaaa3", "aaaaaaaaaa2"])
        #expect(history.entries.first?.watchedAt == at(4))
    }

    @Test func onlyTheLatestAreKept() {
        let history = WatchHistory(directory: temporaryDirectory())
        for n in 0...WatchHistory.limit { history.record(video("v\(n)"), at: at(Double(n))) }
        #expect(history.entries.count == WatchHistory.limit)
        #expect(history.entries.first?.video.id == "v\(WatchHistory.limit)")
        #expect(!history.entries.contains { $0.video.id == "v0" }) // the oldest goes
    }

    @Test func removeAndClear() {
        let history = WatchHistory(directory: temporaryDirectory())
        history.record(video("aaaaaaaaaa1"))
        history.record(video("aaaaaaaaaa2"))
        history.remove("aaaaaaaaaa1")
        #expect(history.entries.map(\.video.id) == ["aaaaaaaaaa2"])
        history.remove("unknown0001") // nothing to remove
        #expect(history.entries.count == 1)
        history.clear()
        #expect(history.entries.isEmpty)
    }

    @Test func historySurvivesTheAppClosing() {
        let directory = temporaryDirectory()
        let history = WatchHistory(directory: directory)
        history.record(video("aaaaaaaaaa1"), at: at(1))
        history.record(video("aaaaaaaaaa2"), at: at(2))
        let reopened = WatchHistory(directory: directory)
        #expect(reopened.entries.map(\.video.id) == ["aaaaaaaaaa2", "aaaaaaaaaa1"])
        #expect(reopened.entries.first?.watchedAt == at(2))
        #expect(reopened.entries.first?.video.title == "Video aaaaaaaaaa2")
        reopened.clear()
        #expect(WatchHistory(directory: directory).entries.isEmpty)
    }
}
