import Foundation

/// One of the two lists YouTube makes for the account. They're read apart, each on its own schedule.
public enum AccountFeed: String, CaseIterable, Sendable {
    case home, subscriptions

    public var url: URL {
        switch self {
        case .home: URL(string: "https://www.youtube.com/")!
        case .subscriptions: URL(string: "https://www.youtube.com/feed/subscriptions")!
        }
    }

    /// yt-dlp's name for it, for when the page can't be read.
    var ytDlpURL: String { self == .home ? ":ytrec" : ":ytsubs" }

    /// How often it's read while the app is on screen. Subscriptions is one request for every
    /// channel at once, so new videos show within a minute; Home isn't in time order, and reading
    /// it more often would only reshuffle it.
    public var interval: TimeInterval { self == .home ? 5 * 60 : 60 }

    /// Read this recently, it's current enough when the app comes back on screen.
    public var fresh: TimeInterval { self == .home ? 60 : 30 }

    var title: String { self == .home ? tr("Home") : tr("Subscriptions") }
}

/// Reads YouTube's Home or Subscriptions the way the YouTube app gets them: one page request with
/// the account's cookies (about a second), instead of a yt-dlp run. The first page is what
/// YouTube shows on opening it: about 100 videos for Subscriptions, 20 for Home.
public struct AccountFeedReader: Sendable {
    /// The page's config when the cookies didn't sign in.
    static let signedOut = #""LOGGED_IN":false"#

    public let web: YouTubeWeb
    /// Takes each page's settings, for the other requests made for the account (a like).
    public let client: YouTubeClient?

    public init(web: YouTubeWeb, client: YouTubeClient? = nil) {
        self.web = web
        self.client = client
    }

    /// Throws `.auth` when the cookies no longer sign in, `.rateLimited` or `.server(5xx)` when
    /// YouTube asks to slow down, another error otherwise. `now` dates the videos ("3 days ago").
    public func read(_ feed: AccountFeed, cookies text: String, now: Date = .now) async throws -> AccountFeedParser.Page {
        let response = try await web.get(feed.url, cookie: NetscapeCookies.cookieHeader(NetscapeCookies.parse(text), now: now))
        if response.url?.absoluteString.contains("accounts.google.com") == true { throw StandaloneError.auth }
        if response.status == 429 { throw StandaloneError.rateLimited }
        if (500...599).contains(response.status) { throw StandaloneError.server(response.status) }
        if response.status != 200 { throw StandaloneError.server(response.status) }
        let html = response.text
        if html.contains(Self.signedOut) { throw StandaloneError.auth }
        guard let data = SubscriptionsImport.initialData(html) else { throw StandaloneError.other("YouTube's page had no videos") }
        client?.config = SubscriptionsImport.config(html)
        return try AccountFeedParser.parse(data, now: now)
    }
}

/// The videos on a YouTube page's `ytInitialData`, in its order: `lockupViewModel` (today's web
/// client) and `videoRenderer` (before it). No Shorts, ads, playlists, live or upcoming streams.
/// Dates are YouTube's "3 days ago", so approximate.
///
/// Android reads the page with org.json, which keeps the keys' order; JSONSerialization doesn't, so
/// keys are visited sorted. The videos themselves are in arrays, whose order is kept.
public enum AccountFeedParser {
    public struct Page: Equatable, Sendable {
        public var videos: [Video]
        public var avatars: [String: String]
    }

    public static func parse(_ json: Data, now: Date) throws -> Page {
        let root: Any
        do {
            root = try JSONSerialization.jsonObject(with: json)
        } catch {
            throw StowError.parse("ytInitialData: \(error.localizedDescription)")
        }
        return parse(root: root, now: now)
    }

    static func parse(root: Any, now: Date) -> Page {
        var videos: [Video] = []
        var ids = Set<String>()
        var avatars: [String: String] = [:]
        walk(root) { key, object in
            let parsed = key == "lockupViewModel" ? lockup(object, now: now) : renderer(object, now: now)
            guard let (video, avatar) = parsed, !video.isShort, ids.insert(video.id).inserted else { return }
            videos.append(video)
            if let avatar, !video.channelId.isEmpty, avatars[video.channelId] == nil { avatars[video.channelId] = avatar }
        }
        return Page(videos: videos, avatars: avatars)
    }

    /// Every object under one of the two keys; doesn't look inside them, nor inside ads.
    private static func walk(_ value: Any, _ found: (String, [String: Any]) -> Void) {
        if let array = value as? [Any] {
            for item in array { walk(item, found) }
        } else if let object = value as? [String: Any] {
            for key in object.keys.sorted() where key != "adSlotRenderer" {
                let child = object[key]!
                if key == "lockupViewModel" || key == "videoRenderer", let child = child as? [String: Any] {
                    found(key, child)
                } else {
                    walk(child, found)
                }
            }
        }
    }

    private static func lockup(_ o: [String: Any], now: Date) -> (Video, String?)? {
        guard string(o, "contentType") == "LOCKUP_CONTENT_TYPE_VIDEO" else { return nil }
        let id = string(o, "contentId")
        guard id.count == 11, let meta = path(o, "metadata", "lockupMetadataViewModel") else { return nil }
        let rows = objects(path(meta, "metadata", "contentMetadataViewModel")?["metadataRows"])
        let parts = rows.flatMap { objects($0["metadataParts"]) }
        let texts = parts.map { path($0, "text").map { string($0, "content") } ?? "" }
        let badges = objects(path(o, "contentImage", "thumbnailViewModel")?["overlays"])
            .flatMap { objects(path($0, "thumbnailBottomOverlayViewModel")?["badges"] ?? path($0, "thumbnailOverlayBadgeViewModel")?["thumbnailBadges"]) }
            .compactMap { path($0, "thumbnailBadgeViewModel") }
        if badges.contains(where: { string($0, "badgeStyle") == "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE" }) { return nil }
        let durationText = badges.map { string($0, "text") }.first { durationSeconds($0) != nil }
        if badges.contains(where: { string($0, "text").lowercased() == "upcoming" })
            || texts.map({ $0.lowercased() }).contains(where: { $0.hasPrefix("premieres") || $0.hasPrefix("scheduled") || $0.hasSuffix("waiting") || $0.hasSuffix("watching") }) {
            return nil
        }
        let membersOnly = rows.flatMap { objects($0["badges"]) }
            .contains { path($0, "badgeViewModel").map { string($0, "badgeStyle") } == "BADGE_MEMBERS_ONLY" }
        // The last part is the age ("3 days ago", read aloud in full); the first, the channel.
        let age = parts.last.map { part in
            let label = string(part, "accessibilityLabel")
            return label.isEmpty ? path(part, "text").map { string($0, "content") } ?? "" : label
        } ?? ""
        let collaborator = objects(path(meta, "image", "avatarStackViewModel", "rendererContext", "commandContext", "onTap", "innertubeCommand",
                                        "showDialogCommand", "panelLoadingStrategy", "inlineContent", "dialogViewModel", "customContent",
                                        "listViewModel")?["listItems"]).first.flatMap { path($0, "listItemViewModel") }
        let collaboratorTitle = collaborator.flatMap { path($0, "title") }.map { string($0, "content") } ?? ""
        let channelTitle = collaboratorTitle.isEmpty ? texts.first ?? "" : collaboratorTitle
        let avatarImage = path(meta, "image", "decoratedAvatarViewModel", "avatar", "avatarViewModel", "image")
            ?? objects(path(meta, "image", "avatarStackViewModel")?["avatars"]).first.flatMap { path($0, "avatarViewModel", "image") }
        let title = path(meta, "title").map { string($0, "content") } ?? ""
        let video = Video(
            id: id,
            channelId: firstChannelId(meta) ?? "",
            channelTitle: channelTitle,
            title: title.isEmpty ? id : title,
            publishedAt: ageSeconds(age).map { now.addingTimeInterval(-$0) },
            thumbnailURL: path(o, "contentImage", "thumbnailViewModel", "image").flatMap(largest) ?? thumbnail(id),
            isMembersOnly: membersOnly,
            liveStatus: age.lowercased().contains("streamed") ? "was_live" : nil,
            durationSeconds: durationText.flatMap(durationSeconds),
            // After the channel: "11K", read aloud as "11 thousand views".
            viewCount: parts.dropFirst().lazy.compactMap { part in
                viewCount(string(part, "accessibilityLabel")) ?? path(part, "text").flatMap { viewCount(string($0, "content")) }
            }.first
        )
        return (video, avatarImage.flatMap(largest))
    }

    private static func renderer(_ o: [String: Any], now: Date) -> (Video, String?)? {
        let id = string(o, "videoId")
        guard id.count == 11 else { return nil }
        let overlays = objects(o["thumbnailOverlays"]).compactMap { path($0, "thumbnailOverlayTimeStatusRenderer") }
        if overlays.contains(where: { ["LIVE", "UPCOMING"].contains(string($0, "style")) }) || o["upcomingEventData"] != nil { return nil }
        let badges = objects(o["badges"]).compactMap { path($0, "metadataBadgeRenderer").map { string($0, "style") } }
        if badges.contains("BADGE_STYLE_TYPE_LIVE_NOW") { return nil }
        let byline = path(o, "ownerText") ?? path(o, "shortBylineText") ?? path(o, "longBylineText")
        let owner = objects(byline?["runs"]).first
        let age = path(o, "publishedTimeText").map(text) ?? ""
        let channelId = owner.flatMap { path($0, "navigationEndpoint", "browseEndpoint") }.map { string($0, "browseId") } ?? ""
        let title = path(o, "title").map(text) ?? ""
        let video = Video(
            id: id,
            channelId: channelId.hasPrefix("UC") ? channelId : "",
            channelTitle: owner.map { string($0, "text") } ?? "",
            title: title.isEmpty ? id : title,
            publishedAt: ageSeconds(age).map { now.addingTimeInterval(-$0) },
            thumbnailURL: path(o, "thumbnail").flatMap(largest) ?? thumbnail(id),
            isMembersOnly: badges.contains("BADGE_STYLE_TYPE_MEMBERS_ONLY"),
            liveStatus: age.lowercased().contains("streamed") ? "was_live" : nil,
            durationSeconds: path(o, "lengthText").map(text).flatMap(durationSeconds),
            viewCount: (path(o, "viewCountText").map(text)).flatMap(viewCount) ?? (path(o, "shortViewCountText").map(text)).flatMap(viewCount)
        )
        let avatar = path(o, "channelThumbnailSupportedRenderers", "channelThumbnailWithLinkRenderer", "thumbnail").flatMap(largest)
        return (video, avatar)
    }

    /// "12:34" or "1:02:03" in seconds; nil for anything else ("LIVE", "Members only").
    public static func durationSeconds(_ text: String) -> Int? {
        let parts = text.trimmingCharacters(in: .whitespaces).split(separator: ":", omittingEmptySubsequences: false)
        guard (2...3).contains(parts.count),
              parts.allSatisfy({ !$0.isEmpty && $0.count < 10 && $0.allSatisfy { $0.isASCII && $0.isNumber } }) else { return nil }
        return parts.reduce(0) { total, part in total * 60 + Int(part)! }
    }

    /// "3 days ago", "Streamed 2 hours ago", "3d ago", "1mo ago": how long ago, in seconds.
    public static func ageSeconds(_ text: String) -> TimeInterval? {
        let lowered = text.lowercased()
        let range = NSRange(lowered.startIndex..., in: lowered)
        guard let match = longAge.firstMatch(in: lowered, range: range) ?? shortAge.firstMatch(in: lowered, range: range),
              let countRange = Range(match.range(at: 1), in: lowered), let unitRange = Range(match.range(at: 2), in: lowered),
              let count = Double(lowered[countRange]) else { return nil }
        let unit: TimeInterval
        switch lowered[unitRange] {
        case "second", "s": unit = 1
        case "minute", "min", "m": unit = 60
        case "hour", "h": unit = 3600
        case "day", "d": unit = 86_400
        case "week", "w": unit = 7 * 86_400
        case "month", "mo": unit = 30 * 86_400
        case "year", "y": unit = 365 * 86_400
        default: return nil
        }
        return count * unit
    }

    /// "11 thousand views", "1.2M views", "1,234 views", "1 view", "No views"; nil for anything else ("669 watching").
    public static func viewCount(_ text: String) -> Int? {
        let lowered = text.trimmingCharacters(in: .whitespaces).lowercased()
        if lowered == "no views" { return 0 }
        guard let match = views.firstMatch(in: lowered, range: NSRange(lowered.startIndex..., in: lowered)),
              let numberRange = Range(match.range(at: 1), in: lowered),
              let number = Double(lowered[numberRange].replacingOccurrences(of: ",", with: "")), number < 1e15 else { return nil }
        let unit: Double = switch Range(match.range(at: 2), in: lowered).map({ lowered[$0] }) {
        case "k", "thousand": 1_000
        case "m", "million": 1_000_000
        case "b", "billion": 1_000_000_000
        default: 1
        }
        return Int((number * unit).rounded())
    }

    nonisolated(unsafe) private static let views = try! NSRegularExpression(pattern: #"^(\d[\d,]*(?:\.\d+)?)\s*(k|m|b|thousand|million|billion)?\s+views?$"#)
    nonisolated(unsafe) private static let longAge = try! NSRegularExpression(pattern: #"(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago"#)
    nonisolated(unsafe) private static let shortAge = try! NSRegularExpression(pattern: #"(\d+)\s*(mo|min|s|m|h|d|w|y)\s+ago"#)

    private static func thumbnail(_ id: String) -> String { "https://i.ytimg.com/vi/\(id)/hqdefault.jpg" }

    /// The first channel id a lockup's text links to (a collaboration lists every channel; the
    /// first is the uploader). The page's order is image, then metadata: those go first here too.
    private static func firstChannelId(_ value: Any) -> String? {
        if let object = value as? [String: Any] {
            if let id = object["browseId"] as? String, id.hasPrefix("UC") { return id }
            let first = ["image", "metadata"].filter { object[$0] != nil }
            for key in first + object.keys.sorted().filter({ !first.contains($0) }) {
                if let id = firstChannelId(object[key]!) { return id }
            }
        } else if let array = value as? [Any] {
            for item in array { if let id = firstChannelId(item) { return id } }
        }
        return nil
    }

    /// The widest of an image's `sources` (view models) or `thumbnails` (renderers).
    private static func largest(_ image: [String: Any]) -> String? {
        let list = objects(image["sources"] ?? image["thumbnails"])
        guard let best = list.max(by: { width($0) < width($1) }) else { return nil }
        let url = string(best, "url")
        guard !url.isEmpty else { return nil }
        return url.hasPrefix("//") ? "https:" + url : url
    }

    private static func width(_ o: [String: Any]) -> Int { (o["width"] as? NSNumber)?.intValue ?? 0 }

    /// {"simpleText": "…"} or {"runs": [{"text": "…"}, …]}.
    private static func text(_ o: [String: Any]) -> String {
        let simple = string(o, "simpleText")
        return simple.isEmpty ? objects(o["runs"]).map { string($0, "text") }.joined() : simple
    }

    private static func string(_ o: [String: Any], _ key: String) -> String {
        switch o[key] {
        case let value as String: value
        case let value as NSNumber: value.stringValue
        default: ""
        }
    }

    private static func path(_ o: [String: Any], _ keys: String...) -> [String: Any]? {
        var current: [String: Any]? = o
        for key in keys { current = current?[key] as? [String: Any] }
        return current
    }

    private static func objects(_ value: Any?) -> [[String: Any]] {
        (value as? [Any])?.compactMap { $0 as? [String: Any] } ?? []
    }
}

/// A fresh first page of a feed, then the older entries a previous (longer) read had below it.
public enum AccountFeedMerge {
    public static func merge<T>(_ fresh: [T], _ older: [T], limit: Int, id: (T) -> String) -> [T] {
        var ids = Set(fresh.map(id))
        return Array((fresh + older.filter { ids.insert(id($0)).inserted }).prefix(limit))
    }

    public static func merge(_ fresh: [Video], _ older: [Video], limit: Int) -> [Video] {
        merge(fresh, older, limit: limit, id: \.id)
    }
}
