import Foundation
import Testing
@testable import Stow

/// The tab you're on, tapped again: up first, a refresh once the list is at the top.
@Suite struct TabTapTests {
    @Test func aTapAwayFromTheTopGoesUp() {
        #expect(TabTapRules.action(atTop: false, refreshes: true, refreshing: false) == .toTop)
        #expect(TabTapRules.action(atTop: false, refreshes: false, refreshing: false) == .toTop)
        // Also while a refresh runs: the fresh videos land at the top.
        #expect(TabTapRules.action(atTop: false, refreshes: true, refreshing: true) == .toTop)
    }

    @Test func aTapAtTheTopRefreshes() {
        #expect(TabTapRules.action(atTop: true, refreshes: true, refreshing: false) == .refresh)
    }

    @Test func aTapAtTheTopDoesNothingWithoutARefreshOrDuringOne() {
        #expect(TabTapRules.action(atTop: true, refreshes: false, refreshing: false) == .nothing)
        #expect(TabTapRules.action(atTop: true, refreshes: true, refreshing: true) == .nothing)
    }

    @Test func theTopIsATopInsetBelowTheEdge() {
        // Under 100 pt of bars the content rests at -100.
        #expect(TabTapRules.isAtTop(offset: -100, insetTop: 100))
        // Pulled down past it (the bounce) is still the top; a point of rounding too.
        #expect(TabTapRules.isAtTop(offset: -140, insetTop: 100))
        #expect(TabTapRules.isAtTop(offset: -99.5, insetTop: 100))
        #expect(!TabTapRules.isAtTop(offset: -90, insetTop: 100))
        #expect(!TabTapRules.isAtTop(offset: 600, insetTop: 100))
    }

    @Test func pulledDownPastTheTopIsNotAtRest() {
        #expect(TabTapRules.isPastTop(offset: -152, insetTop: 100))
        #expect(!TabTapRules.isPastTop(offset: -100, insetTop: 100))
        #expect(!TabTapRules.isPastTop(offset: 40, insetTop: 100))
    }
}
