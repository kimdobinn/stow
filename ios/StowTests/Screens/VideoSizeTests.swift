import Foundation
import StowKit
import Testing
@testable import Stow

/// The feed at each video size, and the small screen in Settings that shows it.
@Suite struct VideoSizeScreenTests {
    /// An iPhone 17 Pro: 402 × 874 pt, 116 pt of bars at the top and an 83 pt tab bar.
    private let phone = FeedPreviewRules(screen: CGSize(width: 402, height: 874), barsTop: 116, barsBottom: 83)

    @Test func thumbnailsAreSixteenByNineAtEverySize() {
        // Large: the screen's width less a margin each side.
        #expect(FeedLayout.thumbnail(.large, width: 402) == CGSize(width: 370, height: 370.0 * 9 / 16))
        // Medium: two, with a gap between them.
        #expect(FeedLayout.thumbnail(.medium, width: 402) == CGSize(width: 179, height: 179.0 * 9 / 16))
        // Small: the list row's, whatever the screen.
        #expect(FeedLayout.thumbnail(.small, width: 402) == CGSize(width: 156, height: 87.75))
        #expect(FeedLayout.thumbnail(.small, width: 320) == CGSize(width: 156, height: 87.75))
        // Never negative on no width at all.
        #expect(FeedLayout.thumbnail(.medium, width: 0) == .zero)
    }

    @Test func smallerSizesHaveShorterRows() {
        let large = FeedLayout.rowHeight(.large, width: 402)
        let medium = FeedLayout.rowHeight(.medium, width: 402)
        let small = FeedLayout.rowHeight(.small, width: 402)
        #expect(large > medium && medium > small)
        // As measured in the simulator: about 306, 195 and 104 pt.
        #expect(abs(large - 306) < 2)
        #expect(abs(medium - 195) < 2)
        #expect(abs(small - 104) < 2)
    }

    @Test func smallerSizesShowMoreVideos() {
        // Home at its top (large title and chips): about 2, 6 and 5 and a half.
        #expect((1.5...2.5).contains(phone.videosShowing(.large)))
        #expect((5.5...6.5).contains(phone.videosShowing(.medium)))
        #expect((5...6).contains(phone.videosShowing(.small)))
        #expect(phone.videosShowing(.medium) > 2.5 * phone.videosShowing(.large))
    }

    @Test func thePreviewKeepsTheScreensShape() {
        #expect(phone.width == 150)
        #expect(abs(phone.scale - 150.0 / 402) < 0.0001)
        #expect(abs(phone.height - 874 * 150.0 / 402) < 0.001)
        // The videos start under the bars, the large title and the chips.
        let top: CGFloat = 116 + FeedPreviewRules.largeTitle + FeedPreviewRules.chips
        #expect(phone.top == top)
        #expect(top == 220)
    }

    @Test func thePreviewDrawsRowsDownToTheScreensEnd() {
        // 654 pt from the chips to the screen's end: 3 large rows, 4 of two, 7 of the list.
        #expect(phone.rows(.large) == 3)
        #expect(phone.rows(.medium) == 4)
        #expect(phone.rows(.small) == 7)
    }

    @Test func aScreenNotMeasuredYetDrawsNothing() {
        let none = FeedPreviewRules(screen: .zero, barsTop: 0, barsBottom: 0)
        #expect(none.scale == 0)
        #expect(none.height == 0)
        #expect(none.rows(.medium) == 0)
        #expect(none.videosShowing(.small) == 0)
    }
}
