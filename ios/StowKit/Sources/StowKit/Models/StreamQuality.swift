import CoreGraphics
import Foundation

/// The most a streamed video plays at. Auto caps nothing (beyond the app's 1080p ceiling): the
/// player starts low and steps up as the connection allows, like YouTube.
public enum StreamQuality: String, Codable, Sendable, CaseIterable, Identifiable {
    case auto, p1080, p720, p480, p360

    public var id: String { rawValue }

    /// Streams stop at 1080p like downloads: YouTube's HLS also lists 1440p and 4K, in VP9.
    public static let ceilingHeight = 1080

    public var height: Int? {
        switch self {
        case .auto: nil
        case .p1080: 1080
        case .p720: 720
        case .p480: 480
        case .p360: 360
        }
    }

    public var label: String { height.map(Self.name(height:)) ?? tr("Auto") }

    /// For `AVPlayerItem.preferredMaximumResolution`. A square as wide as the quality's 16:9 width,
    /// so an upright video (720×1280) counts as 720p like a wide one (1280×720) instead of being
    /// held to 720 pixels tall.
    public var maximumResolution: CGSize {
        let side = Self.longSide(height ?? Self.ceilingHeight)
        return CGSize(width: side, height: side)
    }

    /// "720p".
    public static func name(height: Int) -> String { "\(height)p" }

    /// The quality YouTube would call a picture this size (720 for 1280×720, 720×1280 or a cropped
    /// 1280×534): the smallest whose short side and 16:9 long side both hold it. Nil before the
    /// player knows the size.
    public static func height(forPresentation size: CGSize) -> Int? {
        let short = min(size.width, size.height)
        let long = max(size.width, size.height)
        guard short > 0 else { return nil }
        // A few pixels over (854×480 is 480p) still counts.
        let slack: CGFloat = 8
        return namedHeights.first { short <= CGFloat($0) + slack && long <= longSide($0) + slack } ?? namedHeights.last
    }

    static let namedHeights = [144, 240, 360, 480, 720, 1080, 1440, 2160, 4320]

    private static func longSide(_ height: Int) -> CGFloat { (CGFloat(height) * 16 / 9).rounded(.up) }
}

public extension Video {
    /// Live now or not started yet: nothing to look up ahead of time (the Mac says "live" and
    /// "upcoming", yt-dlp "is_live" and "is_upcoming").
    var isLiveOrUpcoming: Bool {
        ["live", "is_live", "upcoming", "is_upcoming"].contains(liveStatus ?? "")
    }
}
