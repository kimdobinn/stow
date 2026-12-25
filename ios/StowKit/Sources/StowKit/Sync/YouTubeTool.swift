import Foundation

/// How StowKit reaches YouTube: the app plugs in its yt-dlp wrapper, tests a fake.
///
/// The listing calls return yt-dlp's JSON as it printed it (StowKit parses it with
/// `YouTubeListing` and `Comments`, so the parsing is tested here). `cookies` is a Netscape
/// cookies.txt for members-only videos, or nil; the caller deletes it afterwards. Calls throw
/// `CancellationError` when stopped, and a short message (yt-dlp's ERROR lines) otherwise.
public protocol YouTubeTool: Sendable {
    /// yt-dlp's `-j` answer for one video (title, formats, duration, …).
    func info(videoId: String, cookies: URL?) async throws -> String

    /// `ytsearch<count>:<query> --flat-playlist -J`. A new search stops the previous one.
    func search(_ query: String, count: Int) async throws -> String

    /// `https://www.youtube.com/channel/<id>/<tab> --flat-playlist -J --playlist-end <count>`.
    /// A channel without live streams has no "streams" tab: that throws.
    func channelTab(channelId: String, tab: ChannelTab, count: Int) async throws -> String

    /// `-j --skip-download --write-comments` with `Comments.limits` and comment_sort=top, trimmed
    /// with `Comments.trim` or not (StowKit trims again before saving).
    func comments(videoId: String, cookies: URL?) async throws -> String

    /// Where AVPlayer can stream the video from (YouTube's HLS manifest, H.264 up to 1080p).
    func stream(_ video: Video, cookies: URL?) async throws -> StreamInfo

    /// `stream` again, after what it gave last time stopped working (or never did): the thorough
    /// way, past any shortcut that gave it.
    func streamAgain(_ video: Video, cookies: URL?) async throws -> StreamInfo

    /// When YouTube last refused a stream because the connection asked too much; nil if it hasn't.
    var streamsRefusedAt: Date? { get }

    /// What a download in `quality` would take, in bytes; nil when yt-dlp doesn't say.
    func downloadSize(_ video: Video, cookies: URL?, quality: DownloadQuality) async throws -> Int64?

    /// Downloads the video (H.264 video and AAC audio, merged to .mp4) into `directory`, named
    /// `<id>.mp4`, and returns the file. `progress` gets 0…1, from any thread.
    ///
    /// What's downloaded so far stays in `<directory>/.parts/<id>/` when the download fails or is
    /// canceled, so the next try resumes it; the download queue deletes it when a download is
    /// dropped for good (`LocalStore.partsDirectory(for:)`).
    func download(_ video: Video, cookies: URL?, quality: DownloadQuality, to directory: URL,
                  progress: @escaping @Sendable (Double) -> Void) async throws -> URL

    /// Stops the download of this video id, if one is running (the task is canceled too).
    func cancel(videoId: String)

    /// `--flat-playlist -J --playlist-end <count> <url>` (`count` 0: `--playlist-items 0`, the
    /// page's own fields only), with the cookies when given. Any listing: a channel tab, a
    /// playlist, or one of YouTube's feeds (`:ytrec`, `:ytsubs`, `:ythistory`). A run that only
    /// warned about the cookies returns with `cookiesRejected` set.
    func flatListing(_ url: String, count: Int, cookies: URL?) async throws -> FlatListing

    /// `--simulate --mark-watched <watch url>` with the cookies: YouTube records a view.
    func markWatched(videoId: String, cookies: URL) async throws
}

/// yt-dlp's flat-playlist answer, and whether YouTube took the cookies.
public struct FlatListing: Hashable, Sendable {
    public var json: String
    /// The run succeeded, but its warnings say the cookies are missing, invalid or expired.
    public var cookiesRejected: Bool

    public init(json: String, cookiesRejected: Bool = false) {
        self.json = json
        self.cookiesRejected = cookiesRejected
    }
}

public extension YouTubeTool {
    var streamsRefusedAt: Date? { nil }

    /// Tools with only one way.
    func streamAgain(_ video: Video, cookies: URL?) async throws -> StreamInfo {
        try await stream(video, cookies: cookies)
    }

    /// Tools that predate standalone mode (test fakes) list nothing.
    func flatListing(_ url: String, count: Int, cookies: URL?) async throws -> FlatListing {
        throw StandaloneError.other("This YouTube tool can't list \(url)")
    }

    func markWatched(videoId: String, cookies: URL) async throws {
        throw StandaloneError.other("This YouTube tool can't mark videos watched")
    }
}

public enum ChannelTab: String, Sendable {
    case videos, streams
}

/// A playable stream for AVPlayer.
public struct StreamInfo: Hashable, Sendable {
    public var url: URL
    /// HTTP headers AVPlayer must send (AVURLAssetHTTPHeaderFieldsKey).
    public var headers: [String: String]
    /// Separate audio, when the video URL has none (AVPlayer then needs a composition).
    public var audioURL: URL?
    /// How long YouTube keeps the URL working.
    public var expiresAt: Date?
    /// The picture's height when the stream is one fixed file (no HLS); nil for HLS, which
    /// offers several, or when yt-dlp didn't say.
    public var height: Int?
    /// The watch page's description, counts, chapters and storyboard, which the same lookup finds.
    public var details: VideoDetails?
    /// The best sound on its own (AAC), for "Listen only": much less data than any picture.
    public var listenURL: URL?
    /// When the URLs start working (nil: at once): YouTube holds them back for a few seconds when
    /// it has ads before the video, and refuses them until then.
    public var availableAt: Date?

    public init(url: URL, headers: [String: String] = [:], audioURL: URL? = nil, expiresAt: Date? = nil, height: Int? = nil,
                details: VideoDetails? = nil, listenURL: URL? = nil, availableAt: Date? = nil) {
        self.url = url
        self.headers = headers
        self.audioURL = audioURL
        self.expiresAt = expiresAt
        self.height = height
        self.details = details
        self.listenURL = listenURL
        self.availableAt = availableAt
    }

    /// `expiresAt`, else what the URLs themselves say.
    public var urlsExpireAt: Date? {
        expiresAt ?? [url, audioURL, listenURL].compactMap { $0.flatMap(Self.expiry(of:)) }.min()
    }

    /// googlevideo URLs carry their expiry as `expire=<unix time>`, HLS manifests as `/expire/<unix time>/`.
    public static func expiry(of url: URL) -> Date? {
        if let value = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?
            .first(where: { $0.name == "expire" })?.value, let seconds = TimeInterval(value) {
            return Date(timeIntervalSince1970: seconds)
        }
        let components = url.pathComponents
        if let index = components.firstIndex(of: "expire"), index + 1 < components.count,
           let seconds = TimeInterval(components[index + 1]) {
            return Date(timeIntervalSince1970: seconds)
        }
        return nil
    }
}
