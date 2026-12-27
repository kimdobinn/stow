import Foundation
import Testing
@testable import StowKit

/// Loading the start of videos on screen: on which networks, and which videos.
@MainActor
@Suite struct LoadAheadRulesTests {
    @Test func wifiAlwaysLoadsAhead() {
        #expect(LoadAheadRules.allowed(on: .wifi, onMobile: false))
        #expect(LoadAheadRules.allowed(on: .wifi, onMobile: true))
    }

    @Test func mobileDataOnlyWhenTheSettingSaysSo() {
        #expect(!LoadAheadRules.allowed(on: .cellular, onMobile: false))
        #expect(LoadAheadRules.allowed(on: .cellular, onMobile: true))
    }

    @Test func neverInLowDataModeOrOffline() {
        let lowDataWifi = NetworkStatus(isConnected: true, isMetered: true, isConstrained: true)
        #expect(!LoadAheadRules.allowed(on: lowDataWifi, onMobile: false))
        #expect(!LoadAheadRules.allowed(on: lowDataWifi, onMobile: true))
        #expect(!LoadAheadRules.allowed(on: .offline, onMobile: true))
        // Downloads go by the metered flag as before.
        #expect(!lowDataWifi.allowsDownloads(wifiOnly: true))
        #expect(lowDataWifi.allowsDownloads(wifiOnly: false))
    }

    @Test func theFirstTwoOnScreenLessTheOnePlaying() {
        #expect(LoadAheadRules.wanted(shown: ["a", "b", "c"], playing: nil, allowed: true) == ["a", "b"])
        #expect(LoadAheadRules.wanted(shown: ["a", "b", "c"], playing: "a", allowed: true) == ["b", "c"])
        #expect(LoadAheadRules.wanted(shown: [], playing: nil, allowed: true) == [])
        #expect(LoadAheadRules.wanted(shown: ["a", "b"], playing: nil, allowed: false) == [])
    }

    @Test func theSettingIsOffUntilTurnedOnAndIsKept() {
        let defaults = freshDefaults()
        #expect(!Prefs(defaults: defaults).loadAheadOnMobile)
        Prefs(defaults: defaults).loadAheadOnMobile = true
        #expect(Prefs(defaults: defaults).loadAheadOnMobile)
        #expect(defaults.bool(forKey: "loadAheadOnMobile"))
    }

    @Test func theCacheSaysWhenALookupComesIn() async throws {
        let cache = StreamCache { _, _ in StreamInfo(url: URL(string: "https://example.com/a.m3u8")!) }
        let video = Video(id: "aaaaaaaaaaa", channelId: "c", channelTitle: "C", title: "A", publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
        var found: [String] = []
        cache.onFound = { found.append($0) }
        _ = try await cache.stream(video)
        #expect(found == ["aaaaaaaaaaa"])
        _ = try await cache.stream(video)
        #expect(found.count == 1)
    }
}
