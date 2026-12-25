import StowKit
import SwiftUI
import UIKit

/// The video's touches, in UIKit for exact timing: a tap reports at once (no waiting to rule out
/// a double tap, which the player works out itself), a hold reports when it starts and ends, and
/// an up or down drag reports as it moves and how fast it ended.
struct VideoGestures: UIViewRepresentable {
    var onTap: (CGPoint, CGSize) -> Void
    var onHold: (Bool) -> Void
    /// Vertical drag: the distance so far (down is positive), and when it ends, its speed.
    var onDrag: (CGFloat) -> Void
    var onDragEnd: (CGFloat, CGFloat) -> Void
    /// In full screen, a drag up or down a side changes a level instead (`PlayerSwipe`); nil elsewhere.
    var levels: PlayerLevels?
    var onLevelDrag: () -> Void = {}

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        let coordinator = context.coordinator
        let tap = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.tapped(_:)))
        let hold = UILongPressGestureRecognizer(target: coordinator, action: #selector(Coordinator.held(_:)))
        hold.minimumPressDuration = 0.4
        hold.delegate = coordinator
        coordinator.hold = hold
        let pan = UIPanGestureRecognizer(target: coordinator, action: #selector(Coordinator.panned(_:)))
        pan.delegate = coordinator
        [tap, hold, pan].forEach(view.addGestureRecognizer)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.parent = self
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: VideoGestures?
        weak var hold: UILongPressGestureRecognizer?
        /// What the drag under way does.
        private var swipe = PlayerSwipe.leave

        @objc func tapped(_ gesture: UITapGestureRecognizer) {
            guard let view = gesture.view else { return }
            parent?.onTap(gesture.location(in: view), view.bounds.size)
        }

        @objc func held(_ gesture: UILongPressGestureRecognizer) {
            switch gesture.state {
            case .began: parent?.onHold(true)
            case .ended, .cancelled, .failed: parent?.onHold(false)
            default: break
            }
        }

        @objc func panned(_ gesture: UIPanGestureRecognizer) {
            guard let view = gesture.view else { return }
            if swipe != .leave {
                // Full screen can end under the finger (the phone turned): then it does nothing more.
                guard let levels = parent?.levels else { return }
                let distance = gesture.translation(in: view).y
                switch gesture.state {
                case .began:
                    parent?.onLevelDrag()
                    levels.begin(swipe, distance: distance, height: view.bounds.height)
                case .changed: levels.move(swipe, distance: distance)
                case .ended, .cancelled: levels.end()
                default: break
                }
                return
            }
            switch gesture.state {
            case .changed: parent?.onDrag(gesture.translation(in: view).y)
            case .ended, .cancelled: parent?.onDragEnd(gesture.translation(in: view).y, gesture.velocity(in: view).y)
            default: break
            }
        }

        /// Once the hold has begun, 2× lasts until the finger lifts, wherever it moves: no drag (this
        /// view's, the page's scrolling, the player's) may start and cancel it. Moving before then is
        /// a drag, and the hold gives way. Only drags wait: the buttons over the video must not (they
        /// would wait for the hold to fail, which happens as the finger lifts, too late for a tap).
        func gestureRecognizer(_ gesture: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            gesture === hold && other is UIPanGestureRecognizer
        }

        /// Only up and down: sideways belongs to the seek bar.
        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
            guard let pan = gesture as? UIPanGestureRecognizer, let view = pan.view else { return true }
            let velocity = pan.velocity(in: view)
            swipe = .leave
            guard parent?.levels != nil else { return abs(velocity.y) > abs(velocity.x) }
            let point = pan.location(in: view), moved = pan.translation(in: view)
            guard let found = PlayerSwipe.starting(at: CGPoint(x: point.x - moved.x, y: point.y - moved.y),
                                                   motion: CGVector(dx: velocity.x, dy: velocity.y), in: view.bounds.size) else { return false }
            swipe = found
            return true
        }
    }
}
