import Foundation

/// YouTube's Home and Subscriptions, read the way the website gets them: one page request each with
/// the account's cookies (about a second), instead of a yt-dlp run. The first page is what YouTube
/// shows on opening it: about 100 videos for Subscriptions, 20 for Home. (The iPhone app's reader.)
struct FeedPageReader: Sendable {
    /// Gets a URL with a Cookie header; tests pass their own.
    var get: @Sendable (URL, String) async throws -> YouTubeHTTP.Response = { try await YouTubeHTTP.get($0, cookie: $1) }

    static func url(_ feed: AccountFeedKind) -> URL {
        switch feed {
        case .home: URL(string: "https://www.youtube.com/")!
        case .subscriptions: URL(string: "https://www.youtube.com/feed/subscriptions")!
        }
    }

    /// Throws as `YouTubeService.fetchFeedPage` says. `now` dates the videos ("3 days ago").
    func read(_ feed: AccountFeedKind, cookiesFile: URL, now: Date = .now) async throws -> [FeedVideo] {
        guard let cookies = try? String(contentsOf: cookiesFile, encoding: .utf8) else { throw StowError.notSignedIn }
        let response = try await get(Self.url(feed), Self.cookieHeader(cookies, now: now))
        if response.status == 429 || (500...599).contains(response.status) { throw StowError.slowDown(response.status) }
        if response.url?.host()?.hasSuffix("accounts.google.com") == true { throw StowError.authExpired }
        guard response.status == 200 else { throw StowError.parse("YouTube's page answered HTTP \(response.status)") }
        // The page's config when the cookies didn't sign in.
        if response.data.range(of: Data(#""LOGGED_IN":false"#.utf8)) != nil { throw StowError.authExpired }
        guard let data = Self.initialData(response.data) else { throw StowError.parse("YouTube's page had no data") }
        let videos = try FeedPageParser.parse(data, now: now)
        // Nothing recognised is more likely a new page layout than an empty account.
        guard !videos.isEmpty else { throw StowError.parse("YouTube's page had no videos") }
        return videos
    }

    // MARK: The page

    /// The object in `var ytInitialData = {…};` (or `window["ytInitialData"] = {…};`).
    static func initialData(_ html: Data) -> Data? {
        for marker in ["var ytInitialData = ", "window[\"ytInitialData\"] = ", "ytInitialData = "] {
            if let range = html.range(of: Data(marker.utf8)), let object = jsonObject(in: html, from: range.upperBound) {
                return object
            }
        }
        return nil
    }

    /// The balanced `{…}` starting at `start` (strings and escapes respected).
    private static func jsonObject(in data: Data, from start: Data.Index) -> Data? {
        data.withUnsafeBytes { (bytes: UnsafeRawBufferPointer) -> Data? in
            var index = start - data.startIndex
            while index < bytes.count, bytes[index] == UInt8(ascii: " ") { index += 1 }
            guard index < bytes.count, bytes[index] == UInt8(ascii: "{") else { return nil }
            let begin = index
            var depth = 0
            var inString = false
            var escaped = false
            while index < bytes.count {
                let c = bytes[index]
                index += 1
                if inString {
                    if escaped { escaped = false } else if c == UInt8(ascii: "\\") { escaped = true } else if c == UInt8(ascii: "\"") { inString = false }
                } else if c == UInt8(ascii: "\"") {
                    inString = true
                } else if c == UInt8(ascii: "{") {
                    depth += 1
                } else if c == UInt8(ascii: "}") {
                    depth -= 1
                    if depth == 0 { return Data(bytes[begin..<index]) }
                }
            }
            return nil
        }
    }

    // MARK: Cookies

    /// The youtube.com cookies of a Netscape cookies.txt as a `Cookie:` header.
    static func cookieHeader(_ text: String, now: Date = .now) -> String {
        var seen = Set<String>()
        var pairs = text.split(whereSeparator: \.isNewline)
            .compactMap { raw -> (domain: String, name: String, value: String)? in
                var line = raw[...]
                if line.hasPrefix("#HttpOnly_") { line = line.dropFirst("#HttpOnly_".count) } else if line.hasPrefix("#") { return nil }
                let fields = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
                guard fields.count == 7, !fields[5].isEmpty else { return nil }
                let host = fields[0].hasPrefix(".") ? String(fields[0].dropFirst()) : fields[0]
                guard host == "youtube.com" || host == "www.youtube.com" else { return nil }
                // 0 is a session cookie.
                if let expires = Double(fields[4]), expires > 0, expires <= now.timeIntervalSince1970 { return nil }
                return (host, fields[5], fields[6])
            }
            // The most specific domain's value wins.
            .sorted { ($0.domain.count, $0.name) > ($1.domain.count, $1.name) }
            .filter { seen.insert($0.name).inserted }
            .sorted { $0.name < $1.name }
            .map { "\($0.name)=\($0.value)" }
        if !seen.contains("SOCS") { pairs.append(YouTubeHTTP.consentCookie) }
        return pairs.joined(separator: "; ")
    }
}

/// The videos in a YouTube page's `ytInitialData`, in its order: `lockupViewModel` (today's web
/// client) and `videoRenderer` (before it). No Shorts, ads, playlists, live or upcoming streams.
/// JSONSerialization doesn't keep keys in order, so they're visited sorted; the videos themselves
/// are in arrays, whose order is kept.
enum FeedPageParser {
    static func parse(_ json: Data, now: Date) throws -> [FeedVideo] {
        let root: Any
        do {
            root = try JSONSerialization.jsonObject(with: json)
        } catch {
            throw StowError.parse("ytInitialData: \(error.localizedDescription)")
        }
        var videos: [FeedVideo] = []
        var ids = Set<String>()
        walk(root) { key, object in
            guard let video = key == "lockupViewModel" ? lockup(object, now: now) : renderer(object, now: now),
                  (video.duration ?? .infinity) > AccountFeedClient.shortsMaxSeconds,
                  ids.insert(video.id).inserted else { return }
            videos.append(video)
        }
        return videos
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

    private static func lockup(_ o: [String: Any], now: Date) -> FeedVideo? {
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
        if badges.contains(where: { string($0, "text").lowercased() == "upcoming" })
            || texts.map({ $0.lowercased() }).contains(where: {
                $0.hasPrefix("premieres") || $0.hasPrefix("scheduled") || $0.hasSuffix("waiting") || $0.hasSuffix("watching")
            }) {
            return nil
        }
        // The last part is the age ("3 days ago", read aloud in full); the first, the channel.
        let age = parts.last.map { part in
            let label = string(part, "accessibilityLabel")
            return label.isEmpty ? path(part, "text").map { string($0, "content") } ?? "" : label
        } ?? ""
        let collaborator = objects(path(meta, "image", "avatarStackViewModel", "rendererContext", "commandContext", "onTap", "innertubeCommand",
                                        "showDialogCommand", "panelLoadingStrategy", "inlineContent", "dialogViewModel", "customContent",
                                        "listViewModel")?["listItems"]).first.flatMap { path($0, "listItemViewModel", "title") }
        let collaboratorTitle = collaborator.map { string($0, "content") } ?? ""
        let title = path(meta, "title").map { string($0, "content") } ?? ""
        return FeedVideo(
            id: id,
            channelId: firstChannelId(meta) ?? "",
            channelTitle: collaboratorTitle.isEmpty ? texts.first ?? "" : collaboratorTitle,
            title: title.isEmpty ? id : title,
            duration: badges.lazy.compactMap { durationSeconds(string($0, "text")) }.first,
            thumbnailURL: path(o, "contentImage", "thumbnailViewModel", "image").flatMap(largest) ?? thumbnail(id),
            isMembersOnly: rows.flatMap { objects($0["badges"]) }
                .contains { path($0, "badgeViewModel").map { string($0, "badgeStyle") } == "BADGE_MEMBERS_ONLY" },
            isLive: false,
            wasLive: age.lowercased().contains("streamed"),
            timestamp: ageSeconds(age).map { (now.timeIntervalSince1970 - $0).rounded() }
        )
    }

    private static func renderer(_ o: [String: Any], now: Date) -> FeedVideo? {
        let id = string(o, "videoId")
        guard id.count == 11 else { return nil }
        let overlays = objects(o["thumbnailOverlays"]).compactMap { path($0, "thumbnailOverlayTimeStatusRenderer") }
        if overlays.contains(where: { ["LIVE", "UPCOMING", "SHORTS"].contains(string($0, "style")) }) || o["upcomingEventData"] != nil { return nil }
        let badges = objects(o["badges"]).compactMap { path($0, "metadataBadgeRenderer").map { string($0, "style") } }
        if badges.contains("BADGE_STYLE_TYPE_LIVE_NOW") { return nil }
        let byline = path(o, "ownerText") ?? path(o, "shortBylineText") ?? path(o, "longBylineText")
        let owner = objects(byline?["runs"]).first
        let age = path(o, "publishedTimeText").map(text) ?? ""
        let channelId = owner.flatMap { path($0, "navigationEndpoint", "browseEndpoint") }.map { string($0, "browseId") } ?? ""
        let title = path(o, "title").map(text) ?? ""
        return FeedVideo(
            id: id,
            channelId: channelId.hasPrefix("UC") ? channelId : "",
            channelTitle: owner.map { string($0, "text") } ?? "",
            title: title.isEmpty ? id : title,
            duration: path(o, "lengthText").map(text).flatMap(durationSeconds),
            thumbnailURL: path(o, "thumbnail").flatMap(largest) ?? thumbnail(id),
            isMembersOnly: badges.contains("BADGE_STYLE_TYPE_MEMBERS_ONLY"),
            isLive: false,
            wasLive: age.lowercased().contains("streamed"),
            timestamp: ageSeconds(age).map { (now.timeIntervalSince1970 - $0).rounded() }
        )
    }

    /// "12:34" or "1:02:03" in seconds; nil for anything else ("LIVE", "Members only").
    static func durationSeconds(_ text: String) -> Double? {
        let parts = text.trimmingCharacters(in: .whitespaces).split(separator: ":", omittingEmptySubsequences: false)
        guard (2...3).contains(parts.count),
              parts.allSatisfy({ !$0.isEmpty && $0.count < 10 && $0.allSatisfy { $0.isASCII && $0.isNumber } }) else { return nil }
        return parts.reduce(0) { total, part in total * 60 + Double(part)! }
    }

    /// "3 days ago", "Streamed 2 hours ago", "3d ago", "1mo ago": how long ago, in seconds.
    static func ageSeconds(_ text: String) -> TimeInterval? {
        let lowered = text.lowercased()
        let match = lowered.firstMatch(of: /(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago/).map { ($0.1, $0.2) }
            ?? lowered.firstMatch(of: /(\d+)\s*(mo|min|s|m|h|d|w|y)\s+ago/).map { ($0.1, $0.2) }
        guard let match, let count = Double(match.0) else { return nil }
        let unit: TimeInterval
        switch match.1 {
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

    private static func thumbnail(_ id: String) -> URL? { URL(string: "https://i.ytimg.com/vi/\(id)/hqdefault.jpg") }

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
    private static func largest(_ image: [String: Any]) -> URL? {
        func width(_ o: [String: Any]) -> Int { (o["width"] as? NSNumber)?.intValue ?? 0 }
        guard let best = objects(image["sources"] ?? image["thumbnails"]).max(by: { width($0) < width($1) }) else { return nil }
        let url = string(best, "url")
        return url.isEmpty ? nil : URL(string: url.hasPrefix("//") ? "https:" + url : url)
    }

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
