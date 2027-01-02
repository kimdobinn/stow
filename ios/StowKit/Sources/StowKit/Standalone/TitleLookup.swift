import Foundation

/// Where `VideoTitles` gets titles from (tests have their own).
public protocol TitleLooking: Sendable {
    /// Videos asked for at a time, at most.
    static var batch: Int { get }
    /// The titles of these videos when YouTube is asked in `hl`. One that's missing is gone from
    /// YouTube (or private). Throws when YouTube refuses or can't be reached.
    func titles(_ ids: [String], hl: String) async throws -> [String: String]
}

/// Many videos' titles in any language with two small requests: YouTube makes an unnamed playlist
/// of up to 50 videos for a link that lists them (`watch_videos`), and its `next` answer lists
/// that playlist's titles in the language asked for. Nothing about the account is sent.
public struct TitleLookup: TitleLooking {
    public static let batch = 50

    let web: YouTubeWeb
    /// Between two requests, so a batch that has to be split doesn't come as a burst.
    let pause: Duration

    public init(web: YouTubeWeb = YouTubeWeb(), pause: Duration = .milliseconds(500)) {
        self.web = web
        self.pause = pause
    }

    static let nextURL = URL(string: "https://www.youtube.com/youtubei/v1/next?prettyPrint=false&fields="
        + "contents.twoColumnWatchNextResults.playlist.playlist.contents.playlistPanelVideoRenderer(videoId,title,unplayableText)")!

    public func titles(_ ids: [String], hl: String) async throws -> [String: String] {
        guard !ids.isEmpty else { return [:] }
        if let playlist = try await playlist(of: ids) { return try await titles(inPlaylist: playlist, hl: hl) }
        // One video that's gone and YouTube makes no playlist at all: ask for each half.
        guard ids.count > 1 else { return [:] }
        let half = ids.count / 2
        var found: [String: String] = [:]
        for part in [Array(ids[..<half]), Array(ids[half...])] {
            try await Task.sleep(for: pause)
            found.merge(try await titles(part, hl: hl)) { first, _ in first }
        }
        return found
    }

    /// The unnamed playlist of these videos: the redirect says which. Nil without one.
    private func playlist(of ids: [String]) async throws -> String? {
        let url = URL(string: "https://www.youtube.com/watch_videos?video_ids=" + ids.joined(separator: ","))!
        let response = try await web.redirect(url)
        if response.status == 429 { throw StandaloneError.rateLimited }
        guard (300...399).contains(response.status), let location = response.location else { throw StandaloneError.server(response.status) }
        return try Self.playlist(location: location)
    }

    /// The `list` of a watch page's address. An address that isn't a watch
    /// page is YouTube refusing (a check for robots).
    static func playlist(location: String) throws -> String? {
        guard let parts = URLComponents(string: location), parts.path == "/watch" else { throw StandaloneError.rateLimited }
        return parts.queryItems?.first { $0.name == "list" }?.value.flatMap { $0.isEmpty ? nil : $0 }
    }

    private func titles(inPlaylist playlist: String, hl: String) async throws -> [String: String] {
        var request = URLRequest(url: Self.nextURL, timeoutInterval: YouTubeWeb.timeout)
        request.httpMethod = "POST"
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "context": ["client": ["clientName": "WEB", "clientVersion": VideoLikes.clientVersion, "hl": hl, "gl": "US"]],
            "playlistId": playlist,
        ])
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(YouTubeWeb.userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue(YouTubeWeb.consentCookie, forHTTPHeaderField: "Cookie")
        let response = try await web.send(request)
        if response.status == 429 { throw StandaloneError.rateLimited }
        guard response.status == 200 else { throw StandaloneError.server(response.status) }
        return try Self.parse(response.data)
    }

    /// The playlist's titles by video. Throws when it lists no videos: an answer of another shape,
    /// which says nothing about them.
    static func parse(_ data: Data) throws -> [String: String] {
        var node = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        for key in ["contents", "twoColumnWatchNextResults", "playlist", "playlist"] { node = node?[key] as? [String: Any] }
        let videos = (node?["contents"] as? [[String: Any]] ?? []).compactMap { $0["playlistPanelVideoRenderer"] as? [String: Any] }
        guard !videos.isEmpty else { throw StandaloneError.other("no videos in YouTube's playlist") }
        var titles: [String: String] = [:]
        for video in videos {
            guard let id = video["videoId"] as? String, let title = video["title"] as? [String: Any] else { continue }
            let text = title["simpleText"] as? String ?? (title["runs"] as? [[String: Any]] ?? []).compactMap { $0["text"] as? String }.joined()
            // "[Private video]", in the language asked for: YouTube's words, not a title.
            if video["unplayableText"] != nil, text.hasPrefix("["), text.hasSuffix("]") { continue }
            if !text.isEmpty { titles[id] = text }
        }
        return titles
    }
}
