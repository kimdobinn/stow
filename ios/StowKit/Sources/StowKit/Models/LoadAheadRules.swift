import Foundation

/// Which videos on screen have their start loaded ahead of a tap, and when (pure, so it's tested).
/// Looking a stream up ahead (`StreamPrefetch`) costs next to nothing; this loads the video itself.
public enum LoadAheadRules {
    /// Videos held ready at once.
    public static let count = 2

    /// Always on Wi-Fi; on mobile data (or a hotspot) only when the setting is on; never in Low
    /// Data Mode.
    public static func allowed(on network: NetworkStatus, onMobile: Bool) -> Bool {
        network.isConnected && !network.isConstrained && (!network.isMetered || onMobile)
    }

    /// The videos to hold ready: the first few of those on screen, less the one playing.
    public static func wanted(shown: [String], playing: String?, allowed: Bool) -> [String] {
        allowed ? Array(shown.filter { $0 != playing }.prefix(count)) : []
    }
}
