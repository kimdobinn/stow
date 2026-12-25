import Foundation

/// The search results screen's filter chips, as YouTube's own filters: YouTube reads them from
/// the results page's `sp` parameter, and yt-dlp lists that page like any other.
///
/// `sp` is a small protobuf, base64-encoded: field 1 is the sort order, field 2 the filters
/// (1 upload date, 2 type, 3 length). Results are always videos only (type 1), as `ytsearch` asks.
public struct SearchFilters: Hashable, Sendable {
    public enum UploadDate: Int, CaseIterable, Sendable {
        case any = 0, today = 2, thisWeek = 3, thisMonth = 4, thisYear = 5

        public var label: String {
            switch self {
            case .any: tr("Any time")
            case .today: tr("Today")
            case .thisWeek: tr("This week")
            case .thisMonth: tr("This month")
            case .thisYear: tr("This year")
            }
        }
    }

    public enum Length: Int, CaseIterable, Sendable {
        // YouTube's numbers: "short" is 1, "long" 2 and the middle one, added later, 3.
        case any = 0, under4 = 1, between4And20 = 3, over20 = 2

        public var label: String {
            switch self {
            case .any: tr("Any length")
            case .under4: tr("Under 4 minutes")
            case .between4And20: tr("4–20 minutes")
            case .over20: tr("Over 20 minutes")
            }
        }

        /// In the order YouTube lists them (not their numbers' order).
        public static let listed: [Length] = [.any, .under4, .between4And20, .over20]
    }

    public enum Sort: Int, CaseIterable, Sendable {
        case relevance = 0, uploadDate = 2, viewCount = 3

        public var label: String {
            switch self {
            case .relevance: tr("Relevance")
            case .uploadDate: tr("Upload date")
            case .viewCount: tr("View count")
            }
        }
    }

    public var uploadDate: UploadDate
    public var length: Length
    public var sort: Sort

    public init(uploadDate: UploadDate = .any, length: Length = .any, sort: Sort = .relevance) {
        self.uploadDate = uploadDate
        self.length = length
        self.sort = sort
    }

    /// Nothing picked: a plain search.
    public var isDefault: Bool { self == SearchFilters() }

    /// YouTube's `sp` value (before URL encoding), e.g. "CAISBAgCEAE=" for today's videos, newest first.
    public var sp: String {
        var filters: [UInt8] = []
        if uploadDate != .any { filters += [0x08, UInt8(uploadDate.rawValue)] }
        filters += [0x10, 0x01]
        if length != .any { filters += [0x18, UInt8(length.rawValue)] }
        var message: [UInt8] = []
        if sort != .relevance { message += [0x08, UInt8(sort.rawValue)] }
        message += [0x12, UInt8(filters.count)] + filters
        return Data(message).base64EncodedString()
    }

    /// The results page yt-dlp lists for `query` with these filters.
    public func resultsURL(for query: String) -> String {
        "https://www.youtube.com/results?search_query=\(Self.escape(query))&sp=\(Self.escape(sp))"
    }

    /// Everything but unreserved ASCII escaped ("+", "=" and "/" of base64 included).
    private static func escape(_ text: String) -> String {
        let unreserved = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        return text.addingPercentEncoding(withAllowedCharacters: unreserved) ?? text
    }
}
