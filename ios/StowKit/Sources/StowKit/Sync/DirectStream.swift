import Foundation
import os

/// Finds a video's stream with one request to YouTube (a fraction of a second), instead of a
/// yt-dlp run (Python, the watch page and then this same request).
///
/// It asks as yt-dlp's `ios_producer` client: H.264 and AAC up to 1080p with YouTube's HLS, no
/// JavaScript challenge to solve, no cookies. Anything it can't settle (members-only, live, age
/// limits, "sign in to confirm", an answer YouTube changed) throws, and the caller goes to yt-dlp,
/// which knows every other way in. The answer has no chapters or storyboard, so `details` stays nil.
public struct DirectStream: Sendable {
    static let url = URL(string: "https://www.youtube.com/youtubei/v1/player?prettyPrint=false")!
    static let clientVersion = "0.147.945"
    static let userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    /// All it may take: past this yt-dlp is the better bet.
    public static let timeout: TimeInterval = 4

    private let web: YouTubeWeb
    private let now: @Sendable () -> Date
    private let refusal = OSAllocatedUnfairLock<Date?>(initialState: nil)

    /// When YouTube last took this connection for a robot ("Sign in to confirm you're not a bot"),
    /// which comes of asking too much: nothing is looked up ahead of a tap for a while after.
    public var refusedAt: Date? { refusal.withLock { $0 } }

    /// Tests pass a session with a stub URLProtocol.
    public init(session: URLSession? = nil, now: @escaping @Sendable () -> Date = { .now }) {
        self.web = YouTubeWeb(session: session ?? Self.makeSession())
        self.now = now
    }

    /// No cookies are sent or kept. One session for the app's life, so the connection stays warm
    /// from one lookup to the next.
    private static func makeSession() -> URLSession {
        let configuration = YouTubeWeb.makeSession().configuration
        configuration.timeoutIntervalForRequest = timeout
        configuration.timeoutIntervalForResource = timeout
        return URLSession(configuration: configuration)
    }

    /// Whether to ask at all: members-only videos need the cookies, and live ones their own handling.
    public static func canAsk(_ video: Video) -> Bool { !video.isMembersOnly && !video.isLiveOrUpcoming }

    public func stream(videoId: String) async throws -> StreamInfo {
        let response = try await web.send(Self.request(videoId: videoId))
        guard response.status == 200 else { throw StowError.server("YouTube answered \(response.status)") }
        if Self.isRefusal(response.data) {
            let date = now()
            refusal.withLock { $0 = date }
        }
        return try Self.parse(response.data, videoId: videoId, now: now())
    }

    static func request(videoId: String) throws -> URLRequest {
        var request = URLRequest(url: url, timeoutInterval: timeout)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("92", forHTTPHeaderField: "X-Youtube-Client-Name")
        request.setValue(clientVersion, forHTTPHeaderField: "X-Youtube-Client-Version")
        request.setValue("https://www.youtube.com", forHTTPHeaderField: "Origin")
        let client: [String: Any] = [
            "clientName": "IOS_PRODUCER", "clientVersion": clientVersion, "deviceMake": "Apple", "deviceModel": "iPhone16,2",
            "userAgent": userAgent, "osName": "iPhone", "osVersion": "18.3.2.22D82",
            "hl": "en", "timeZone": "UTC", "utcOffsetMinutes": 0,
        ]
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "context": ["client": client],
            "videoId": videoId,
            "contentCheckOk": true, "racyCheckOk": true,
            "playbackContext": ["contentPlaybackContext": ["html5Preference": "HTML5_PREF_WANTS"]],
        ] as [String: Any])
        return request
    }

    // MARK: - The answer

    /// Told by the reason: age-restricted and private videos ask to sign in too (`hl` is English).
    static func isRefusal(_ data: Data) -> Bool {
        guard let playability = try? JSONObject(parsing: data).object("playabilityStatus") else { return false }
        return playability.string("status") == "LOGIN_REQUIRED" && (playability.string("reason") ?? "").contains("not a bot")
    }

    /// YouTube's `player` answer as a stream: its HLS manifest, else separate H.264 (up to 1080p)
    /// and AAC. Throws when there's neither, or it isn't plainly a playable, recorded video.
    static func parse(_ data: Data, videoId: String, now: Date) throws -> StreamInfo {
        let answer = try JSONObject(parsing: data)
        let playability = answer.object("playabilityStatus")
        guard playability?.string("status") == "OK" else {
            throw StowError.server(playability?.string("reason") ?? "YouTube didn't say it can be played")
        }
        // YouTube sometimes answers with another video ("not available on this app") in place of the one asked for.
        guard let video = answer.object("videoDetails"), video.string("videoId") == videoId else {
            throw StowError.parse("YouTube answered with another video")
        }
        guard !video.bool("isLive"), !video.bool("isUpcoming"), !video.bool("isPostLiveDvr") else {
            throw StowError.parse("A live stream")
        }
        guard let streaming = answer.object("streamingData") else { throw StowError.parse("No streams") }
        let formats = (streaming.objects("adaptiveFormats") ?? []).filter { $0.string("url") != nil && $0.array("drmFamilies") == nil }
        let audio = bestAudio(formats).flatMap { $0.string("url") }.flatMap(URL.init(string:))
        let availableAt = availableAt(answer, now: now)
        let headers = ["User-Agent": userAgent]
        if let hls = streaming.string("hlsManifestUrl").flatMap(URL.init(string:)) {
            return StreamInfo(url: hls, headers: headers, listenURL: audio, availableAt: availableAt)
        }
        let pictures = formats.filter { ($0.string("mimeType") ?? "").hasPrefix("video/mp4") && ($0.string("mimeType") ?? "").contains("avc1") }
            .filter { quality($0) <= 1080 }
        guard let audio, let picture = pictures.max(by: { rank($0) < rank($1) }),
              let url = picture.string("url").flatMap(URL.init(string:)) else { throw StowError.parse("No streams AVPlayer can play") }
        return StreamInfo(url: url, headers: headers, audioURL: audio, height: quality(picture), listenURL: audio, availableAt: availableAt)
    }

    /// "1080p60" is 1080, also for a wide film whose picture is 1920×800.
    private static func quality(_ format: JSONObject) -> Int {
        let label = (format.string("qualityLabel") ?? "").prefix { $0.isNumber }
        return Int(label) ?? format.int("height") ?? .max
    }

    private static func rank(_ format: JSONObject) -> (Int, Int, Int) {
        (quality(format), format.int("fps") ?? 0, format.int("bitrate") ?? 0)
    }

    /// The best AAC in the video's own language (a dubbed video lists one per language), and not
    /// the volume-levelled copy when there's the plain one.
    private static func bestAudio(_ formats: [JSONObject]) -> JSONObject? {
        func rank(_ format: JSONObject) -> (Int, Int, Int) {
            let track = format.object("audioTrack")
            return (track == nil || track?.bool("audioIsDefault") == true ? 1 : 0, format.bool("isDrc") ? 0 : 1, format.int("bitrate") ?? 0)
        }
        return formats.filter { ($0.string("mimeType") ?? "").hasPrefix("audio/mp4") && ($0.string("mimeType") ?? "").contains("mp4a") }
            .max { rank($0) < rank($1) }
    }

    /// When the links start working (nil: at once). YouTube refuses them for as long as the ads
    /// before the video would have to be watched; worked out as yt-dlp does
    /// (`_get_available_at_timestamp`): each ad's length, or its "skip" time when it has one.
    static func availableAt(_ answer: JSONObject, now: Date) -> Date? {
        var ads: [JSONObject] = []
        for placement in answer.objects("adPlacements") ?? [] {
            guard let renderer = placement.object("adPlacementRenderer"),
                  renderer.object("config")?.object("adPlacementConfig")?.string("kind") == "AD_PLACEMENT_KIND_START",
                  let ad = renderer.object("renderer")?.object("instreamVideoAdRenderer") else { continue }
            ads.append(ad)
        }
        for slot in answer.objects("adSlots") ?? [] {
            guard let renderer = slot.object("adSlotRenderer"),
                  renderer.object("adSlotMetadata")?.string("triggerEvent") == "SLOT_TRIGGER_EVENT_BEFORE_CONTENT",
                  let content = renderer.object("fulfillmentContent")?.object("fulfilledLayout")?
                      .object("playerBytesAdLayoutRenderer")?.object("renderingContent") else { continue }
            if let ad = content.object("instreamVideoAdRenderer") { ads.append(ad) }
            for layout in content.object("playerBytesSequentialLayoutRenderer")?.objects("sequentialLayouts") ?? [] {
                if let ad = layout.object("playerBytesAdLayoutRenderer")?.object("renderingContent")?.object("instreamVideoAdRenderer") {
                    ads.append(ad)
                }
            }
        }
        let wait = ads.reduce(0.0) { total, ad in
            if let skip = ad.number("skipOffsetMilliseconds") { return total + skip / 1000 }
            let query = URLComponents(string: "?" + (ad.string("playerVars") ?? ""))?.queryItems
            return total + (query?.last { $0.name == "length_seconds" }?.value.flatMap(Double.init) ?? 0)
        }
        return wait > 0 ? Date(timeIntervalSince1970: now.timeIntervalSince1970.rounded(.up) + wait) : nil
    }
}
