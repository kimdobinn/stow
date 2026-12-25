import StowKit
import SwiftUI
import Testing
import UIKit
@testable import Stow

/// A drag with made-up numbers (there's no finger in a test).
private final class FakePan: UIPanGestureRecognizer {
    var at: CGPoint = .zero
    var moved: CGPoint = .zero
    var speed: CGPoint = .zero
    var phase: UIGestureRecognizer.State = .possible
    override var state: UIGestureRecognizer.State { get { phase } set { phase = newValue } }
    override func location(in view: UIView?) -> CGPoint { at }
    override func translation(in view: UIView?) -> CGPoint { moved }
    override func velocity(in view: UIView?) -> CGPoint { speed }
}

@MainActor
@Suite struct GestureTests {
    private let view = UIView(frame: CGRect(x: 0, y: 0, width: 900, height: 400))
    private let coordinator = VideoGestures.Coordinator()
    private let pan = FakePan()
    private final class Calls { var pulls: [CGFloat] = []; var ends = 0; var levelDrags = 0 }
    private let calls = Calls()

    private func use(_ levels: PlayerLevels?) {
        let calls = calls
        coordinator.parent = VideoGestures(onTap: { _, _ in }, onHold: { _ in }, onDrag: { calls.pulls.append($0) },
                                           onDragEnd: { _, _ in calls.ends += 1 }, levels: levels, onLevelDrag: { calls.levelDrags += 1 })
        if pan.view == nil { view.addGestureRecognizer(pan) }
    }

    /// A drag from `start` down by each of `distances`; whether it was taken up.
    @discardableResult private func drag(from start: CGPoint, _ distances: [CGFloat], end: Bool = true) -> Bool {
        pan.moved = CGPoint(x: 0, y: distances[0])
        pan.at = CGPoint(x: start.x, y: start.y + distances[0])
        pan.speed = CGPoint(x: 0, y: distances[0] * 10)
        guard coordinator.gestureRecognizerShouldBegin(pan) else { return false }
        pan.phase = .began
        coordinator.panned(pan)
        for distance in distances.dropFirst() {
            pan.moved.y = distance
            pan.phase = .changed
            coordinator.panned(pan)
        }
        if end {
            pan.phase = .ended
            coordinator.panned(pan)
        }
        return true
    }

    @Test func theSidesChangeLevelsAndTheMiddlePulls() throws {
        let levels = PlayerLevels()
        use(levels)
        #expect(drag(from: CGPoint(x: 850, y: 200), [10, -90], end: false))
        #expect(levels.shown?.kind == .volume)
        #expect(calls.pulls.isEmpty)
        #expect(calls.levelDrags == 1)
        #expect(drag(from: CGPoint(x: 50, y: 200), [-10, -90]))
        #expect(levels.shown?.kind == .brightness)
        #expect(calls.ends == 0)
        #expect(drag(from: CGPoint(x: 450, y: 200), [10, 90]))
        #expect(calls.pulls == [90])
        #expect(calls.ends == 1)
        levels.stop()
        #expect(levels.shown == nil)
    }

    @Test func outsideFullScreenEveryDragPulls() {
        use(nil)
        #expect(drag(from: CGPoint(x: 50, y: 5), [10, 60]))
        #expect(drag(from: CGPoint(x: 850, y: 395), [-10, -60]))
        #expect(calls.pulls == [60, -60])
        #expect(calls.levelDrags == 0)
    }

    @Test func theEdgesAreLeftAlone() {
        use(PlayerLevels())
        #expect(!drag(from: CGPoint(x: 50, y: 10), [10, 60]))
        #expect(!drag(from: CGPoint(x: 850, y: 390), [-10, -60]))
    }

    /// The phone turned upright under the finger: that drag doesn't become a pull of the page.
    @Test func fullScreenEndingMidDragStopsIt() {
        use(PlayerLevels())
        #expect(drag(from: CGPoint(x: 50, y: 200), [-10, -60], end: false))
        use(nil)
        pan.phase = .cancelled
        coordinator.panned(pan)
        #expect(calls.ends == 0)
        #expect(calls.pulls.isEmpty)
    }

    @Test func theBadgeFadesByItself() async throws {
        let levels = PlayerLevels()
        use(levels)
        drag(from: CGPoint(x: 50, y: 200), [-10, -90])
        #expect(levels.shown != nil)
        for _ in 0..<60 where levels.shown != nil { try await Task.sleep(for: .milliseconds(50)) }
        #expect(levels.shown == nil)
        levels.stop()
    }
}
