import CoreGraphics
import Foundation

/// What the watch page shows about a video beyond its listing: the description, YouTube's counts,
/// the upload date, chapters and the storyboard (the seek bar's previews). From yt-dlp's `-j`
/// answer, or the same fields the stream lookup passes along (see stow_ytdlp.py `_op_stream`).
public struct VideoDetails: Hashable, Codable, Sendable {
    public var description: String?
    public var viewCount: Int?
    public var likeCount: Int?
    public var uploadedAt: Date?
    /// In order, at least two (a single "chapter" is the whole video, so none are kept then).
    public var chapters: [Chapter]
    public var storyboard: Storyboard?

    public init(description: String? = nil, viewCount: Int? = nil, likeCount: Int? = nil, uploadedAt: Date? = nil,
                chapters: [Chapter] = [], storyboard: Storyboard? = nil) {
        self.description = description
        self.viewCount = viewCount
        self.likeCount = likeCount
        self.uploadedAt = uploadedAt
        self.chapters = chapters
        self.storyboard = storyboard
    }

    /// Nothing worth showing (yt-dlp said none of it).
    public var isEmpty: Bool {
        (description ?? "").isEmpty && viewCount == nil && likeCount == nil && uploadedAt == nil
            && chapters.isEmpty && storyboard == nil
    }

    /// The chapter playing at `seconds`, if the video has chapters.
    public func chapter(at seconds: Double) -> Chapter? {
        Chapter.index(in: chapters, at: seconds).map { chapters[$0] }
    }

    // MARK: - Reading yt-dlp's JSON

    public static func parse(json: String) throws -> VideoDetails {
        parse(try JSONObject(parsing: json).raw)
    }

    /// yt-dlp's info dict (or the stream lookup's `details`, which has the same keys).
    public static func parse(_ raw: [String: Any]) -> VideoDetails {
        let info = JSONObject(raw)
        let duration = info.number("duration") ?? 0
        return VideoDetails(
            description: info.string("description")?.trimmingCharacters(in: .whitespacesAndNewlines),
            viewCount: info.int("view_count"),
            likeCount: info.int("like_count"),
            uploadedAt: uploadDate(info),
            chapters: Chapter.parse(info.objects("chapters") ?? [], duration: duration),
            storyboard: Storyboard.pick(info.objects("formats") ?? [], duration: duration))
    }

    /// The exact time when yt-dlp has it, else the day (`upload_date`, YYYYMMDD, in UTC).
    private static func uploadDate(_ info: JSONObject) -> Date? {
        if let seconds = info.number("timestamp") ?? info.number("release_timestamp"), seconds > 0 {
            return Date(epochSeconds: seconds)
        }
        guard let day = info.string("upload_date") ?? info.string("release_date"), day.count == 8 else { return nil }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "UTC")
        formatter.dateFormat = "yyyyMMdd"
        return formatter.date(from: day)
    }
}

/// A part of a video, as the uploader named it in the description (yt-dlp's `chapters`).
public struct Chapter: Hashable, Codable, Sendable, Identifiable {
    /// Seconds.
    public var start: Double
    public var end: Double
    public var title: String

    public init(start: Double, end: Double, title: String) {
        self.start = start
        self.end = end
        self.title = title
    }

    public var id: Double { start }

    /// In order; titles trimmed; each ends where the next starts (the last at `duration` when
    /// yt-dlp gave none). Fewer than two is none.
    static func parse(_ objects: [JSONObject], duration: Double) -> [Chapter] {
        let starts = objects.compactMap { object -> (Double, Double?, String)? in
            guard let start = object.number("start_time"), start.isFinite, start >= 0 else { return nil }
            let title = (object.string("title") ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return (start, object.number("end_time"), title)
        }
        .sorted { $0.0 < $1.0 }
        var chapters: [Chapter] = []
        for (index, (start, end, title)) in starts.enumerated() {
            let next = index + 1 < starts.count ? starts[index + 1].0 : nil
            let stop = next ?? end ?? duration
            guard stop > start else { continue }
            chapters.append(Chapter(start: start, end: stop, title: title))
        }
        return chapters.count >= 2 ? chapters : []
    }

    /// Which of `chapters` (in order) is playing at `seconds`: the last to start by then.
    public static func index(in chapters: [Chapter], at seconds: Double) -> Int? {
        guard let first = chapters.first else { return nil }
        guard seconds >= first.start else { return 0 }
        return chapters.lastIndex { $0.start <= seconds }
    }

    /// Where each chapter sits along the seek bar, 0…1 of `duration` (the player's figure, which
    /// may differ a little from the listing's): from its start to the next one's.
    public static func segments(_ chapters: [Chapter], duration: Double) -> [ClosedRange<Double>] {
        guard duration > 0, chapters.count >= 2 else { return [] }
        return chapters.enumerated().compactMap { index, chapter in
            let start = min(max(chapter.start / duration, 0), 1)
            let end = index + 1 < chapters.count ? min(max(chapters[index + 1].start / duration, 0), 1) : 1
            return end > start ? start...end : nil
        }
    }

    /// The segments' spans along a bar `width` points wide, `gap` apart (YouTube's small breaks
    /// between chapters; none at the bar's ends). A chapter too short for its gaps isn't drawn.
    public static func spans(_ segments: [ClosedRange<Double>], width: Double, gap: Double) -> [ClosedRange<Double>] {
        segments.enumerated().compactMap { index, segment in
            let start = segment.lowerBound * width + (index > 0 ? gap / 2 : 0)
            let end = segment.upperBound * width - (index < segments.count - 1 ? gap / 2 : 0)
            return end > start ? start...end : nil
        }
    }
}

/// YouTube's timeline preview frames: sprite sheets of `rows` × `columns` small frames, one every
/// `interval` seconds, listed by yt-dlp as the "storyboard" formats (as on the Mac).
public struct Storyboard: Hashable, Codable, Sendable {
    public var frameWidth: Int
    public var frameHeight: Int
    public var rows: Int
    public var columns: Int
    /// Seconds between frames.
    public var interval: Double
    public var duration: Double
    /// The sheets in order; each holds `rows * columns` frames.
    public var sheets: [URL]

    public init(frameWidth: Int, frameHeight: Int, rows: Int, columns: Int, interval: Double, duration: Double, sheets: [URL]) {
        self.frameWidth = frameWidth
        self.frameHeight = frameHeight
        self.rows = rows
        self.columns = columns
        self.interval = interval
        self.duration = duration
        self.sheets = sheets
    }

    /// One frame: which sheet, and where in it (in the sheet's pixels, top-left origin).
    public struct Frame: Hashable, Sendable {
        public var sheet: URL
        public var rect: CGRect
    }

    public var framesPerSheet: Int { rows * columns }

    /// The frame shown at `seconds`.
    public func frame(at seconds: Double) -> Frame? {
        guard !sheets.isEmpty, framesPerSheet > 0, interval > 0, frameWidth > 0, frameHeight > 0 else { return nil }
        let total = min(sheets.count * framesPerSheet, max(Int((duration / interval).rounded(.up)), 1))
        let time = seconds.isNaN ? 0 : max(seconds, 0)
        let index = min(Int(min(time / interval, Double(total))), total - 1)
        let cell = index % framesPerSheet
        let rect = CGRect(x: (cell % columns) * frameWidth, y: (cell / columns) * frameHeight,
                          width: frameWidth, height: frameHeight)
        return Frame(sheet: sheets[index / framesPerSheet], rect: rect)
    }

    /// The sharpest storyboard among yt-dlp's formats, or nil when it lists none.
    static func pick(_ formats: [JSONObject], duration: Double) -> Storyboard? {
        guard duration > 0 else { return nil }
        let boards = formats.compactMap { format -> Storyboard? in
            guard format.string("format_note") == "storyboard" || format.string("protocol") == "mhtml",
                  let width = format.int("width"), let height = format.int("height"), width > 0, height > 0,
                  let rows = format.int("rows"), let columns = format.int("columns"), rows > 0, columns > 0,
                  let fps = format.number("fps"), fps > 0,
                  let fragments = format.objects("fragments"), !fragments.isEmpty else { return nil }
            let sheets = fragments.compactMap { $0.string("url").flatMap(URL.init(string:)) }
            guard sheets.count == fragments.count else { return nil }
            return Storyboard(frameWidth: width, frameHeight: height, rows: rows, columns: columns,
                              interval: 1 / fps, duration: duration, sheets: sheets)
        }
        return boards.max { $0.frameWidth < $1.frameWidth }
    }
}

public extension Video {
    /// The YouTube link to share, starting at `seconds` when given (from a second in: `&t=83s`).
    func shareURL(at seconds: Double? = nil) -> URL {
        guard let seconds, seconds.isFinite, seconds >= 1 else { return watchURL }
        return URL(string: watchURL.absoluteString + "&t=\(Int(seconds))s") ?? watchURL
    }
}

public extension Format {
    /// "No views", "1 view", "950 views", "1.2M views", as YouTube writes them under a video.
    static func views(_ count: Int) -> String {
        count == 0 ? tr("No views") : count == 1 ? tr("1 view") : tr("%@ views", shortCount(count))
    }

    /// "1 like", "45K likes".
    static func likes(_ count: Int) -> String {
        count == 1 ? tr("1 like") : tr("%@ likes", shortCount(count))
    }
}
