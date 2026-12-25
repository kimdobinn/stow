import Foundation

/// Whether the signed-in account likes a video.
public enum LikeStatus: String, Sendable, Equatable {
    /// `neutral`: neither liked nor disliked.
    case liked, disliked, neutral
}

/// The page settings YouTube's own pages last came with (its client version, which of the
/// browser's accounts is signed in). A request made for the account sends them along, as the web
/// page would; until a page has been read, `VideoLikes` falls back on plain ones. The engine
/// has one, which the feed reader fills in and the likes read.
public final class YouTubeClient: @unchecked Sendable {
    /// The few settings of a page's `ytcfg` that a request for the account sends.
    static let keys = ["INNERTUBE_CONTEXT", "SESSION_INDEX", "INNERTUBE_CONTEXT_CLIENT_NAME", "INNERTUBE_CLIENT_VERSION", "DELEGATED_SESSION_ID"]

    private let lock = NSLock()
    private var stored: Data?

    public init() {}

    /// The last page's settings, or nil before any page was read.
    public var config: [String: Any]? {
        get {
            guard let data = lock.withLock({ stored }) else { return nil }
            return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        }
        set {
            let kept = newValue.map { config in Self.keys.reduce(into: [String: Any]()) { kept, key in kept[key] = config[key] } }
            let data = kept.flatMap { $0.isEmpty ? nil : try? JSONSerialization.data(withJSONObject: $0) }
            lock.withLock { stored = data }
        }
    }
}

/// The account's like on a video, read and set the way YouTube's watch page does it: InnerTube's
/// `next` says whether it's liked (and what to send to change it), `like/like` and
/// `like/removelike` change it. Signed-in requests, with the cookies and their SAPISIDHASH header.
/// This isn't a published API: YouTube can change it, and then likes stop working until it's
/// followed here (nothing else in the app depends on it).
public struct VideoLikes: Sendable {
    /// A video's like as the page gave it: the state, and the page's own parameters for changing
    /// it (nil: none needed).
    public struct Page: Equatable, Sendable {
        public var status: LikeStatus
        public var likeParams: String?
        public var removeParams: String?

        public init(status: LikeStatus, likeParams: String? = nil, removeParams: String? = nil) {
            self.status = status
            self.likeParams = likeParams
            self.removeParams = removeParams
        }
    }

    public let web: YouTubeWeb
    public let client: YouTubeClient

    public static let nextURL = URL(string: "https://www.youtube.com/youtubei/v1/next?prettyPrint=false")!
    public static let likeURL = URL(string: "https://www.youtube.com/youtubei/v1/like/like?prettyPrint=false")!
    public static let removeURL = URL(string: "https://www.youtube.com/youtubei/v1/like/removelike?prettyPrint=false")!
    static let clientVersion = "2.20261201.00.00"
    /// What's sent until one of YouTube's pages has been read: the web client, plainly.
    static var defaultConfig: [String: Any] {
        [
            "INNERTUBE_CONTEXT": ["client": ["clientName": "WEB", "clientVersion": clientVersion, "hl": "en"]],
            "INNERTUBE_CLIENT_VERSION": clientVersion,
            "INNERTUBE_CONTEXT_CLIENT_NAME": 1,
        ]
    }

    public init(web: YouTubeWeb, client: YouTubeClient = YouTubeClient()) {
        self.web = web
        self.client = client
    }

    /// Throws `.auth` when the cookies no longer sign in, `.rateLimited` or `.server` when YouTube
    /// asks to slow down or refuses, another error otherwise.
    public func read(videoId: String, cookies: [NetscapeCookie], now: Date = .now) async throws -> Page {
        let root = try await post(Self.nextURL, ["videoId": videoId], cookies: cookies, now: now)
        guard let page = Self.parse(root) else { throw StandaloneError.other("no like in YouTube's answer") }
        return page
    }

    /// Likes the video, or takes the like back. `page`: what `read` gave, for its parameters.
    /// Throws as `read`.
    public func set(videoId: String, liked: Bool, cookies: [NetscapeCookie], page: Page? = nil, now: Date = .now) async throws {
        var body: [String: Any] = ["target": ["videoId": videoId]]
        if let params = liked ? page?.likeParams : page?.removeParams { body["params"] = params }
        _ = try await post(liked ? Self.likeURL : Self.removeURL, body, cookies: cookies, now: now)
    }

    private func post(_ url: URL, _ fields: [String: Any], cookies: [NetscapeCookie], now: Date) async throws -> Any {
        let config = client.config ?? Self.defaultConfig
        let headers = SubscriptionsImport.headers(config: config, cookies: cookies, now: now)
        // Without the hash YouTube would answer as if signed out, and a like would silently do nothing.
        guard headers["Authorization"] != nil else { throw StandaloneError.auth }
        var body = fields
        body["context"] = config["INNERTUBE_CONTEXT"] ?? Self.defaultConfig["INNERTUBE_CONTEXT"]!
        var request = URLRequest(url: url, timeoutInterval: YouTubeWeb.timeout)
        request.httpMethod = "POST"
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
        let response = try await web.send(request)
        if response.status == 401 || response.status == 403 { throw StandaloneError.auth }
        if response.status == 429 { throw StandaloneError.rateLimited }
        guard (200...299).contains(response.status) else { throw StandaloneError.server(response.status) }
        guard let root = try? JSONSerialization.jsonObject(with: response.data), let object = root as? [String: Any] else {
            throw StandaloneError.other("not JSON from YouTube")
        }
        // The page's own way of saying the cookies didn't sign in.
        let context = (object["responseContext"] as? [String: Any])?["mainAppWebResponseContext"] as? [String: Any]
        if (context?["loggedOut"] as? Bool) == true { throw StandaloneError.auth }
        return object
    }

    /// The like in a `next` answer: the like button's `likeStatus` ("LIKE", "DISLIKE",
    /// "INDIFFERENT") and the parameters its taps send. Nil when there's no like button in it (a
    /// video with likes turned off, or an answer of another shape).
    static func parse(_ root: Any) -> Page? {
        let status: LikeStatus
        switch find(root, "likeStatus") {
        case "LIKE": status = .liked
        case "DISLIKE": status = .disliked
        case "INDIFFERENT": status = .neutral
        default: return nil
        }
        return Page(status: status, likeParams: find(root, "likeParams"), removeParams: find(root, "removeLikeParams"))
    }

    /// The first text under `key`, anywhere in the answer (its place has moved between YouTube's
    /// layouts). JSONSerialization doesn't keep the keys' order, so they're visited sorted.
    private static func find(_ node: Any, _ key: String) -> String? {
        if let object = node as? [String: Any] {
            if let value = object[key] as? String { return value }
            for name in object.keys.sorted() {
                if let found = find(object[name]!, key) { return found }
            }
        } else if let array = node as? [Any] {
            for item in array {
                if let found = find(item, key) { return found }
            }
        }
        return nil
    }
}

/// What came of a tap on the like button, for the toast.
public enum LikeChange: Equatable, Sendable {
    case liked, unliked
    /// YouTube no longer accepts the sign-in.
    case signedOut
    case failed
    /// Another change for this video was still under way.
    case ignored

    public var message: String? {
        switch self {
        case .liked: tr("Added to Liked videos")
        case .unliked: tr("Removed from Liked videos")
        case .signedOut: tr("YouTube signed you out.")
        case .failed: tr("Couldn't change the like. Try again.")
        case .ignored: nil
        }
    }
}
