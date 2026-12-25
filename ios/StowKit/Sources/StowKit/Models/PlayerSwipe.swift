import CoreGraphics
import Foundation

/// What a finger moving up or down on the full-screen video does, by where it started: the left
/// third is the screen's brightness, the right third the volume, and the middle drags the video
/// out of full screen.
public enum PlayerSwipe: Hashable, Sendable {
    case brightness, volume, leave

    /// The share of the height that takes a level from nothing to full.
    public static let travel: CGFloat = 0.75
    /// Starting closer than this to the top belongs to iOS (Notification Center, Control Center)…
    public static let topEdge: CGFloat = 40
    /// …and to the bottom, to the seek bar and iOS's home swipe.
    public static let bottomEdge: CGFloat = 64
    /// How many times further up or down than sideways the finger must go to change a level.
    public static let steepness: CGFloat = 2

    /// nil: nothing (too near an edge, or too much sideways). `motion` is the finger's speed or
    /// distance as it starts; `size` the video area's. The middle asks only for more up or down than
    /// sideways, as outside full screen.
    public static func starting(at start: CGPoint, motion: CGVector, in size: CGSize) -> PlayerSwipe? {
        guard size.width > 0, size.height > 0 else { return nil }
        let up = abs(motion.dy), across = abs(motion.dx)
        let side: PlayerSwipe = start.x < size.width / 3 ? .brightness : start.x > size.width * 2 / 3 ? .volume : .leave
        if side == .leave { return up > across ? .leave : nil }
        guard start.y >= topEdge, start.y <= size.height - bottomEdge, up > across * steepness else { return nil }
        return side
    }
}

/// A level (0…1) following a finger, from where it was. Past either end it stays there, and comes
/// back as soon as the finger turns round.
public struct LevelDrag: Hashable, Sendable {
    public private(set) var level: Double
    private var last: CGFloat
    private let height: CGFloat

    /// `distance`: how far down the finger has already gone when the drag is recognized (that part
    /// doesn't count, so the level doesn't jump).
    public init(level: Double, distance: CGFloat = 0, height: CGFloat) {
        self.level = min(max(level, 0), 1)
        last = distance
        self.height = height
    }

    /// The finger is now `distance` below where it started (negative: above).
    public mutating func move(to distance: CGFloat) {
        defer { last = distance }
        guard height > 0 else { return }
        level = min(max(level - Double((distance - last) / (height * PlayerSwipe.travel)), 0), 1)
    }
}

/// The screen's brightness, which is the whole phone's: changed for the video, and put back when
/// it's over. Each call returns what to set the screen to (nil: leave it).
public struct BorrowedBrightness: Hashable, Sendable {
    /// What it was before the video changed it.
    private var original: Double?
    private var chosen: Double?
    private var isAway = false

    public init() {}

    public mutating func choose(_ level: Double, current: Double) -> Double {
        if original == nil { original = current }
        chosen = level
        return level
    }

    /// Full screen or the player is over.
    public mutating func giveBack() -> Double? {
        // Away, it's been given back already (and may have been changed since).
        defer { self = BorrowedBrightness() }
        return isAway ? nil : original
    }

    /// Another app (or Control Center) comes up.
    public mutating func leaveApp() -> Double? {
        guard original != nil, !isAway else { return nil }
        isAway = true
        return original
    }

    /// Back in the app, still in full screen: the video's level again, unless the brightness was
    /// changed meanwhile (in Control Center, say): then that stays.
    public mutating func returnToApp(current: Double) -> Double? {
        guard isAway, let original, let chosen else { return nil }
        guard abs(current - original) < 0.02 else {
            self = BorrowedBrightness()
            return nil
        }
        isAway = false
        return chosen
    }
}
