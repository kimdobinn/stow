import CoreGraphics
import Foundation
import Testing
@testable import StowKit

@Suite struct PlayerSwipeTests {
    let size = CGSize(width: 900, height: 400)
    let up = CGVector(dx: 0, dy: -100)

    private func swipe(_ x: CGFloat, _ y: CGFloat = 200, _ motion: CGVector? = nil) -> PlayerSwipe? {
        PlayerSwipe.starting(at: CGPoint(x: x, y: y), motion: motion ?? up, in: size)
    }

    @Test func aThirdEach() {
        #expect(swipe(10) == .brightness)
        #expect(swipe(299) == .brightness)
        #expect(swipe(301) == .leave)
        #expect(swipe(599) == .leave)
        #expect(swipe(601) == .volume)
        #expect(swipe(890) == .volume)
        #expect(swipe(10, 200, CGVector(dx: 0, dy: 100)) == .brightness)
    }

    @Test func theSidesNeedAClearlyUprightDrag() {
        let slanted = CGVector(dx: 60, dy: -100)
        #expect(swipe(10, 200, slanted) == nil)
        #expect(swipe(890, 200, slanted) == nil)
        // The middle takes any drag more up or down than sideways, as before.
        #expect(swipe(450, 200, slanted) == .leave)
        #expect(swipe(450, 200, CGVector(dx: 100, dy: 60)) == nil)
        #expect(swipe(10, 200, CGVector(dx: 40, dy: -100)) == .brightness)
        #expect(swipe(10, 200, .zero) == nil)
    }

    @Test func theEdgesBelongToIOSAndTheSeekBar() {
        #expect(swipe(10, 39) == nil)
        #expect(swipe(10, 41) == .brightness)
        #expect(swipe(890, 337) == nil)
        #expect(swipe(890, 335) == .volume)
        // Not so for the middle.
        #expect(swipe(450, 5) == .leave)
        #expect(PlayerSwipe.starting(at: .zero, motion: up, in: .zero) == nil)
    }

    @Test func threeQuartersOfTheHeightIsTheWholeRange() {
        var drag = LevelDrag(level: 0, height: 400)
        drag.move(to: -150)
        #expect(abs(drag.level - 0.5) < 0.0001)
        drag.move(to: -300)
        #expect(abs(drag.level - 1) < 0.0001)
    }

    @Test func startsFromTheLevelItWas() {
        // The first points, before the drag was recognized, don't count.
        var drag = LevelDrag(level: 0.4, distance: 12, height: 400)
        #expect(drag.level == 0.4)
        drag.move(to: 12)
        #expect(drag.level == 0.4)
        drag.move(to: 42)
        #expect(abs(drag.level - 0.3) < 0.0001)
        #expect(LevelDrag(level: 1.7, height: 400).level == 1)
    }

    @Test func turningRoundPastTheEndCountsAtOnce() {
        var drag = LevelDrag(level: 0.9, height: 400)
        drag.move(to: -200)
        #expect(drag.level == 1)
        drag.move(to: -170)
        #expect(abs(drag.level - 0.9) < 0.0001)
        drag.move(to: 1000)
        #expect(drag.level == 0)
    }

    @Test func aViewWithoutHeightChangesNothing() {
        var drag = LevelDrag(level: 0.5, height: 0)
        drag.move(to: -10)
        #expect(drag.level == 0.5)
    }
}

@Suite struct BorrowedBrightnessTests {
    @Test func goesBackToWhatItWasBeforeTheFirstChange() {
        var brightness = BorrowedBrightness()
        #expect(brightness.choose(0.8, current: 0.3) == 0.8)
        #expect(brightness.choose(0.9, current: 0.8) == 0.9)
        #expect(brightness.giveBack() == 0.3)
        #expect(brightness.giveBack() == nil)
    }

    @Test func neverTouchedIsLeftAlone() {
        var brightness = BorrowedBrightness()
        #expect(brightness.leaveApp() == nil)
        #expect(brightness.returnToApp(current: 0.5) == nil)
        #expect(brightness.giveBack() == nil)
    }

    @Test func givenBackWhileAwayAndTakenUpAgain() {
        var brightness = BorrowedBrightness()
        _ = brightness.choose(0.9, current: 0.3)
        #expect(brightness.leaveApp() == 0.3)
        #expect(brightness.leaveApp() == nil)
        #expect(brightness.returnToApp(current: 0.301) == 0.9)
        #expect(brightness.giveBack() == 0.3)
    }

    @Test func changedInControlCenterStays() {
        var brightness = BorrowedBrightness()
        _ = brightness.choose(0.9, current: 0.3)
        _ = brightness.leaveApp()
        #expect(brightness.returnToApp(current: 0.6) == nil)
        #expect(brightness.giveBack() == nil)
        // From there on it's borrowed anew.
        _ = brightness.choose(0.2, current: 0.6)
        #expect(brightness.giveBack() == 0.6)
    }

    @Test func closedWhileAwayNeedsNothing() {
        var brightness = BorrowedBrightness()
        _ = brightness.choose(0.9, current: 0.3)
        _ = brightness.leaveApp()
        #expect(brightness.giveBack() == nil)
    }
}
