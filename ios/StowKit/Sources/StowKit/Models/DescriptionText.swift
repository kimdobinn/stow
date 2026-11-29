import Foundation

/// A video's description, cut into plain text, web links and timestamps ("1:23", "1:02:03"),
/// so the watch page can make links open and timestamps seek, as on YouTube.
public enum DescriptionText {
    public enum Run: Hashable, Sendable {
        case text(String)
        case link(URL, String)
        /// Seconds into the video, and the text as written.
        case time(Int, String)
    }

    public static func runs(_ text: String) -> [Run] {
        let whole = text as NSString
        let all = NSRange(location: 0, length: whole.length)
        var marks: [(range: NSRange, run: Run)] = []
        if let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue) {
            for match in detector.matches(in: text, range: all) {
                guard let url = match.url, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { continue }
                marks.append((match.range, .link(url, whole.substring(with: match.range))))
            }
        }
        for match in timestampPattern.matches(in: text, range: all) {
            let written = whole.substring(with: match.range)
            guard let seconds = seconds(written), !marks.contains(where: { NSIntersectionRange($0.range, match.range).length > 0 }) else { continue }
            marks.append((match.range, .time(seconds, written)))
        }
        marks.sort { $0.range.location < $1.range.location }
        var runs: [Run] = []
        var at = 0
        for mark in marks where mark.range.location >= at {
            if mark.range.location > at {
                runs.append(.text(whole.substring(with: NSRange(location: at, length: mark.range.location - at))))
            }
            runs.append(mark.run)
            at = mark.range.location + mark.range.length
        }
        if at < whole.length { runs.append(.text(whole.substring(from: at))) }
        return runs
    }

    /// "1:23" → 83, "1:02:03" → 3723; nil for what isn't a time ("1:75", "99:99:99" with bad minutes).
    public static func seconds(_ written: String) -> Int? {
        let parts = written.split(separator: ":").map { Int($0) }
        guard (2...3).contains(parts.count), parts.allSatisfy({ $0 != nil }) else { return nil }
        let numbers = parts.compactMap { $0 }
        guard let last = numbers.last, last < 60 else { return nil }
        if numbers.count == 3 {
            guard numbers[1] < 60 else { return nil }
            return numbers[0] * 3600 + numbers[1] * 60 + last
        }
        return numbers[0] * 60 + last
    }

    /// m:ss or h:mm:ss, not inside a longer run of digits, colons or letters (a ratio "16:9:1",
    /// a clock in a URL).
    private static let timestampPattern = try! NSRegularExpression(pattern: #"(?<![\w:.])(?:\d{1,2}:)?\d{1,2}:\d{2}(?![\w:])"#)
}
