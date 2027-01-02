import Foundation

/// Which of a video's titles the lists show. A channel can add translated titles to its videos,
/// and YouTube answers Stow, which asks in English, with the English one when there is one.
public enum TitleLanguage: String, Codable, Sendable, CaseIterable, Identifiable {
    /// As the channel wrote it.
    case original
    /// The channel's own English title, when it added one.
    case english

    public var id: String { rawValue }

    /// The language to ask YouTube in. There's no "original" to ask for: in a language hardly any
    /// channel translates to, YouTube gives the title as it was written.
    public var hl: String {
        switch self {
        case .original: "zu"
        case .english: "en"
        }
    }

    /// Until one is picked: YouTube shows someone reading Korean the Korean titles.
    public static func standard(korean: Bool) -> TitleLanguage { korean ? .original : .english }

    public var label: String {
        switch self {
        case .original: tr("Original titles")
        case .english: tr("English titles")
        }
    }

    public var detail: String {
        switch self {
        case .original: tr("As the channel wrote them")
        case .english: tr("The channel's English titles, when it has them")
        }
    }
}
