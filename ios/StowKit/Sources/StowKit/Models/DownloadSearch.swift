import Foundation

/// Search within Downloads: as you type, the downloads whose title or channel name holds every
/// word of the query, ignoring case and accents. It never reaches YouTube (that's the Search on
/// the other tabs).
public enum DownloadSearch {
    public static func matches(_ item: VideoItem, _ query: String) -> Bool {
        let words = fold(query).split(whereSeparator: \.isWhitespace)
        if words.isEmpty { return true }
        let text = fold(item.video.title + " " + item.video.channelTitle)
        // Literal: by code unit, not by character. A syllable split into its letters is one
        // character, so "녀" wouldn't be found in "녕" as characters.
        return words.allSatisfy { text.range(of: String($0), options: .literal) != nil }
    }

    /// Lower case without accents. NFKD also splits Hangul syllables into their letters, so a
    /// syllable still being typed ("안녀", or "안ㄴ") already matches "안녕".
    static func fold(_ text: String) -> String {
        var scalars = String.UnicodeScalarView()
        for scalar in text.decomposedStringWithCompatibilityMapping.unicodeScalars
        where scalar.properties.generalCategory != .nonspacingMark {
            scalars.append(scalar)
        }
        return String(scalars).lowercased()
    }
}
