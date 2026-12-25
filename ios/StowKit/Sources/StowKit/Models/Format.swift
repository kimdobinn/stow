import Foundation

/// Text the Android app shows for counts, lengths and sizes, so both phones read the same.
public enum Format {
    /// 950, 1.2K, 34K, 1.5M: YouTube's short counts.
    /// In Korean, as YouTube writes them there: 950, 1.2천, 3.4만, 150만, 1.5억, 91억.
    public static func shortCount(_ n: Int, korean: Bool = AppLanguage.shared.isKorean) -> String {
        func trimmed(_ value: Double) -> String {
            let rounded = (value * 10).rounded(.down) / 10
            return rounded == rounded.rounded(.down) ? String(Int(rounded)) : String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), rounded)
        }
        if korean {
            switch n {
            case ..<1_000: return "\(n)"
            case ..<10_000: return trimmed(Double(n) / 1_000) + "천"
            case ..<100_000: return trimmed(Double(n) / 10_000) + "만"
            case ..<100_000_000: return "\(n / 10_000)만"
            case ..<1_000_000_000: return trimmed(Double(n) / 100_000_000) + "억"
            default: return "\(n / 100_000_000)억"
            }
        }
        switch n {
        case ..<1_000: return "\(n)"
        case ..<10_000: return trimmed(Double(n) / 1_000) + "K"
        case ..<1_000_000: return "\(n / 1_000)K"
        case ..<10_000_000: return trimmed(Double(n) / 1_000_000) + "M"
        case ..<1_000_000_000: return "\(n / 1_000_000)M"
        // The most watched videos (the watch page's views): "9.1B", as YouTube writes them.
        case ..<10_000_000_000: return trimmed(Double(n) / 1_000_000_000) + "B"
        default: return "\(n / 1_000_000_000)B"
        }
    }

    /// "1 video", "3 videos"; in Korean "동영상 3개". `noun` is the English one: `Korean.text`
    /// has its Korean.
    public static func count(_ n: Int, _ noun: String, korean: Bool = AppLanguage.shared.isKorean) -> String {
        korean ? "\(Korean.text[noun] ?? noun) \(n)개" : "\(n) \(n == 1 ? noun : noun + "s")"
    }

    /// The nouns `count` is called with (each needs its Korean).
    public static let countedNouns = ["video", "recent video", "channel", "subscription", "group"]

    /// "1 h 5 min", "42 min", "<1 min", "0 min"; in Korean "1시간 5분", "42분", "1분 미만".
    public static func minutes(seconds: Int, korean: Bool = AppLanguage.shared.isKorean) -> String {
        if (1...59).contains(seconds) { return Localized.text("<1 min", korean: korean) }
        let minutes = seconds / 60
        return minutes >= 60 ? Localized.text("%@ h %@ min", korean: korean, [minutes / 60, minutes % 60])
                             : Localized.text("%@ min", korean: korean, [minutes])
    }

    /// "1:02:03", "4:05".
    public static func duration(ms: Int) -> String {
        let total = ms / 1000
        let h = total / 3600, m = (total % 3600) / 60, s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }

    public static func bytes(_ bytes: Int64) -> String {
        let gb = Double(1 << 30), mb = Double(1 << 20)
        if Double(bytes) >= gb { return String(format: "%.1f GB", Double(bytes) / gb) }
        if Double(bytes) >= mb { return String(format: "%.0f MB", Double(bytes) / mb) }
        return "\(bytes / 1024) KB"
    }
}
