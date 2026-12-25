import Foundation
import Testing
@testable import StowKit

/// The size of videos in the feeds: the default, how it's kept, and rows of two at Medium.
@Suite struct VideoSizeTests {
    @MainActor @Test func theFeedStaysLargeUntilPicked() {
        let defaults = freshDefaults()
        #expect(Prefs(defaults: defaults).videoSize == .large)
        Prefs(defaults: defaults).videoSize = .small
        #expect(Prefs(defaults: defaults).videoSize == .small)
        #expect(defaults.string(forKey: "videoSize") == "small")
        Prefs(defaults: defaults).videoSize = .medium
        #expect(Prefs(defaults: defaults).videoSize == .medium)
    }

    @MainActor @Test func aSizeThisVersionDoesNotKnowReadsAsLarge() {
        let defaults = freshDefaults()
        defaults.set("tiny", forKey: "videoSize")
        #expect(Prefs(defaults: defaults).videoSize == .large)
    }

    @Test func theThreeSizesInOrder() {
        #expect(VideoSize.allCases == [.large, .medium, .small])
        #expect(VideoSize.allCases.map(\.label) == ["Large", "Medium", "Small"])
        #expect(VideoSize.allCases.map(\.columns) == [1, 2, 1])
        #expect(VideoSize.allCases.allSatisfy { !$0.detail.isEmpty })
    }

    @Test func mediumPutsVideosInRowsOfTwo() {
        #expect(VideoSize.medium.rows([1, 2, 3, 4]) == [[1, 2], [3, 4]])
        // The odd one out has a row to itself.
        #expect(VideoSize.medium.rows([1, 2, 3]) == [[1, 2], [3]])
        #expect(VideoSize.medium.rows([1]) == [[1]])
        #expect(VideoSize.medium.rows([Int]()).isEmpty)
    }

    @Test func theOtherSizesAreOneVideoARow() {
        #expect(VideoSize.large.rows([1, 2, 3]) == [[1], [2], [3]])
        #expect(VideoSize.small.rows([1, 2, 3]) == [[1], [2], [3]])
        #expect(VideoSize.small.rows([Int]()).isEmpty)
    }
}
