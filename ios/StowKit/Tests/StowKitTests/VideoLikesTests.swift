import Foundation
import Testing
@testable import StowKit

/// The account's like on a video: read from YouTube's `next`, set with `like/like` and
/// `like/removelike`, and kept by the Repository as it's changed. Made-up answers; nothing here
/// reaches YouTube.
@MainActor
@Suite struct VideoLikesTests {
    static let now = Date(timeIntervalSince1970: 1_700_000_000)
    static let cookies = NetscapeCookies.parse("""
    # Netscape HTTP Cookie File
    .youtube.com\tTRUE\t/\tTRUE\t4102444800\tSAPISID\tsid-value
    .youtube.com\tTRUE\t/\tTRUE\t4102444800\tSID\tsession
    """)

    /// A `next` answer cut down to the like button, as the watch page lays it out.
    static func next(_ status: String, signedIn: Bool = true) -> String {
        """
        {"responseContext":{"mainAppWebResponseContext":{"loggedOut":\(!signedIn)}},
         "contents":{"results":[{"segmentedLikeDislikeButtonViewModel":{"likeButtonViewModel":{
           "likeStatusEntity":{"key":"k","likeStatus":"\(status)"},
           "toggleButtonViewModel":{
             "defaultButtonViewModel":{"likeEndpoint":{"status":"LIKE","likeParams":"like-params"}},
             "toggledButtonViewModel":{"likeEndpoint":{"status":"INDIFFERENT","removeLikeParams":"remove-params"}}}}}}]}}
        """
    }

    static func json(_ text: String) throws -> Any { try JSONSerialization.jsonObject(with: Data(text.utf8)) }

    @Test func theLikeButtonSaysWhetherItsLiked() throws {
        #expect(VideoLikes.parse(try Self.json(Self.next("LIKE")))?.status == .liked)
        #expect(VideoLikes.parse(try Self.json(Self.next("DISLIKE")))?.status == .disliked)
        #expect(VideoLikes.parse(try Self.json(Self.next("INDIFFERENT"))) == VideoLikes.Page(status: .neutral, likeParams: "like-params", removeParams: "remove-params"))
    }

    @Test func anAnswerWithoutALikeButtonSaysNothing() throws {
        #expect(VideoLikes.parse(try Self.json(#"{"contents":{"results":[]}}"#)) == nil)
        #expect(VideoLikes.parse(try Self.json(#"{"likeStatus":"SOMETHING_NEW"}"#)) == nil)
    }

    @Test func readingAsksForTheVideoSignedIn() async throws {
        let server = StubServer { _ in (200, Self.next("LIKE")) }
        let likes = VideoLikes(web: YouTubeWeb(session: server.session))
        #expect(try await likes.read(videoId: "video000001", cookies: Self.cookies, now: Self.now).status == .liked)
        let request = try #require(server.requests.first)
        #expect(server.requests.count == 1)
        #expect(request.method == "POST")
        #expect(request.url.absoluteString == VideoLikes.nextURL.absoluteString)
        #expect(request.json["videoId"] as? String == "video000001")
        let client = (request.json["context"] as? [String: Any])?["client"] as? [String: Any]
        #expect(client?["clientName"] as? String == "WEB")
        #expect(client?["clientVersion"] as? String == VideoLikes.clientVersion)
        #expect(request.headers["Cookie"]?.contains("SAPISID=sid-value") == true)
        #expect(request.headers["Authorization"] == "SAPISIDHASH " + SubscriptionsImport.sapisidHash(sid: "sid-value", timestamp: 1_700_000_000))
        #expect(request.headers["Origin"] == "https://www.youtube.com")
        #expect(request.headers["X-Goog-AuthUser"] == "0")
    }

    @Test func aRequestSendsThePagesOwnSettingsOnceThereAreSome() async throws {
        let server = StubServer { _ in (200, Self.next("INDIFFERENT")) }
        let client = YouTubeClient()
        #expect(client.config == nil)
        client.config = [
            "INNERTUBE_CONTEXT": ["client": ["clientName": "WEB", "clientVersion": "2.page"]],
            "INNERTUBE_CLIENT_VERSION": "2.page", "SESSION_INDEX": 2, "DELEGATED_SESSION_ID": "brand-account",
            // The rest of a page's settings isn't kept.
            "SOMETHING_ELSE": "left out",
        ]
        #expect(client.config?["SOMETHING_ELSE"] == nil)
        _ = try await VideoLikes(web: YouTubeWeb(session: server.session), client: client).read(videoId: "video000001", cookies: Self.cookies, now: Self.now)
        let request = try #require(server.requests.first)
        let sent = (request.json["context"] as? [String: Any])?["client"] as? [String: Any]
        #expect(sent?["clientVersion"] as? String == "2.page")
        #expect(request.headers["X-Goog-AuthUser"] == "2")
        #expect(request.headers["X-Goog-PageId"] == "brand-account")
        #expect(request.headers["X-Youtube-Client-Version"] == "2.page")
    }

    @Test func likingAndTakingItBackGoToTheirOwnAddressesWithThePagesParameters() async throws {
        let server = StubServer { _ in (200, "{}") }
        let likes = VideoLikes(web: YouTubeWeb(session: server.session))
        let page = VideoLikes.Page(status: .neutral, likeParams: "like-params", removeParams: "remove-params")
        try await likes.set(videoId: "video000001", liked: true, cookies: Self.cookies, page: page, now: Self.now)
        try await likes.set(videoId: "video000001", liked: false, cookies: Self.cookies, page: page, now: Self.now)
        try await likes.set(videoId: "video000001", liked: true, cookies: Self.cookies, now: Self.now)
        let requests = server.requests
        #expect(requests.map(\.url.absoluteString) == [VideoLikes.likeURL, VideoLikes.removeURL, VideoLikes.likeURL].map(\.absoluteString))
        #expect((requests[0].json["target"] as? [String: Any])?["videoId"] as? String == "video000001")
        #expect(requests[0].json["params"] as? String == "like-params")
        #expect(requests[1].json["params"] as? String == "remove-params")
        // Without a page to go by, the request does without.
        #expect(requests[2].json["params"] == nil)
        #expect(requests.allSatisfy { $0.headers["Authorization"] != nil })
    }

    @Test func cookiesThatNoLongerSignInAreSaidSo() async throws {
        let refused = StubServer { _ in (401, "") }
        await #expect(throws: StandaloneError.auth) {
            try await VideoLikes(web: YouTubeWeb(session: refused.session)).set(videoId: "video000001", liked: true, cookies: Self.cookies, now: Self.now)
        }
        // An answer that came back as for nobody: the like wouldn't have counted.
        let nobody = StubServer { _ in (200, Self.next("INDIFFERENT", signedIn: false)) }
        await #expect(throws: StandaloneError.auth) {
            try await VideoLikes(web: YouTubeWeb(session: nobody.session)).read(videoId: "video000001", cookies: Self.cookies, now: Self.now)
        }
        // No cookie to sign the request with: nothing is sent at all.
        let unused = StubServer { _ in (200, "{}") }
        await #expect(throws: StandaloneError.auth) {
            try await VideoLikes(web: YouTubeWeb(session: unused.session)).set(videoId: "video000001", liked: true, cookies: [], now: Self.now)
        }
        #expect(unused.requests.isEmpty)
    }

    @Test func otherFailuresAreFailures() async throws {
        let slow = StubServer { _ in (429, "") }
        await #expect(throws: StandaloneError.rateLimited) {
            try await VideoLikes(web: YouTubeWeb(session: slow.session)).set(videoId: "video000001", liked: true, cookies: Self.cookies, now: Self.now)
        }
        let bad = StubServer { _ in (400, "{}") }
        await #expect(throws: StandaloneError.server(400)) {
            try await VideoLikes(web: YouTubeWeb(session: bad.session)).set(videoId: "video000001", liked: true, cookies: Self.cookies, now: Self.now)
        }
        let empty = StubServer { _ in (200, "{}") }
        await #expect(throws: StandaloneError.self) {
            try await VideoLikes(web: YouTubeWeb(session: empty.session)).read(videoId: "video000001", cookies: Self.cookies, now: Self.now)
        }
        let page = StubServer { _ in (200, "<html>") }
        await #expect(throws: StandaloneError.self) {
            try await VideoLikes(web: YouTubeWeb(session: page.session)).set(videoId: "video000001", liked: true, cookies: Self.cookies, now: Self.now)
        }
    }

    // The Repository's rules

    /// A signed-in Repository whose youtube.com answers `handler` for the like addresses.
    static func signedIn(_ handler: @escaping (StubServer.Request) -> (Int, String)?) async throws -> StandaloneRepositoryTests.Setup {
        let server = try StandaloneRepositoryTests.youtubeServer { request in
            request.path.hasPrefix("/youtubei/v1/next") || request.path.hasPrefix("/youtubei/v1/like/") ? handler(request) : nil
        }
        let setup = try StandaloneRepositoryTests.make(server: server)
        try await setup.repository.standalone.signIn(cookies: try fixture("fake-cookies.txt"), source: .file, verify: false)
        return setup
    }

    static func likeRequests(_ server: StubServer) -> [String] {
        server.requests.map(\.path).filter { $0.hasPrefix("/youtubei/v1/next") || $0.hasPrefix("/youtubei/v1/like/") }
    }

    @Test func theLikeIsAskedOncePerVideoAndKept() async throws {
        let setup = try await Self.signedIn { _ in (200, Self.next("LIKE")) }
        let repository = setup.repository
        #expect(repository.canLike)
        repository.loadLike("video000001")
        repository.loadLike("video000001")
        #expect(await eventually { repository.likes["video000001"] == .liked })
        repository.loadLike("video000001")
        try await Task.sleep(for: .milliseconds(50))
        #expect(Self.likeRequests(setup.server) == ["/youtubei/v1/next"])
    }

    @Test func aFailedReadIsAskedAgainTheNextTime() async throws {
        let fails = Counter()
        let setup = try await Self.signedIn { _ in fails.next() == 1 ? (500, "") : (200, Self.next("INDIFFERENT")) }
        let repository = setup.repository
        repository.loadLike("video000001")
        #expect(await eventually { Self.likeRequests(setup.server).count == 1 })
        try await Task.sleep(for: .milliseconds(50))
        #expect(repository.likes["video000001"] == nil)
        repository.loadLike("video000001")
        #expect(await eventually { repository.likes["video000001"] == .neutral })
    }

    @Test func likingShowsAtOnceAndSendsThePagesParameters() async throws {
        let setup = try await Self.signedIn { request in request.path.hasPrefix("/youtubei/v1/next") ? (200, Self.next("INDIFFERENT")) : (200, "{}") }
        let repository = setup.repository
        repository.loadLike("video000001")
        #expect(await eventually { repository.likes["video000001"] == .neutral })
        let change = Task { await repository.setLiked("video000001", true) }
        // Before YouTube has answered.
        await Task.yield()
        #expect(repository.likes["video000001"] == .liked)
        #expect(await change.value == .liked)
        #expect(repository.likes["video000001"] == .liked)
        #expect(await repository.setLiked("video000001", false) == .unliked)
        #expect(repository.likes["video000001"] == .neutral)
        let sent = setup.server.requests.filter { $0.path.hasPrefix("/youtubei/v1/like/") }
        #expect(sent.map(\.path) == ["/youtubei/v1/like/like", "/youtubei/v1/like/removelike"])
        #expect(sent.map { $0.json["params"] as? String } == ["like-params", "remove-params"])
    }

    @Test func aLikeYouTubeDidntTakeGoesBack() async throws {
        let setup = try await Self.signedIn { request in request.path.hasPrefix("/youtubei/v1/next") ? (200, Self.next("INDIFFERENT")) : (500, "") }
        let repository = setup.repository
        repository.loadLike("video000001")
        #expect(await eventually { repository.likes["video000001"] == .neutral })
        #expect(await repository.setLiked("video000001", true) == .failed)
        #expect(repository.likes["video000001"] == .neutral)
        // A like on a video never asked about goes back to not known.
        #expect(await repository.setLiked("video000002", true) == .failed)
        #expect(repository.likes["video000002"] == nil)
        #expect(LikeChange.failed.message == "Couldn't change the like. Try again.")
    }

    @Test func aSignInYouTubeNoLongerTakesIsSaidSo() async throws {
        let setup = try await Self.signedIn { _ in (401, "") }
        let repository = setup.repository
        #expect(await repository.setLiked("video000001", true) == .signedOut)
        #expect(repository.likes["video000001"] == nil)
        #expect(repository.standalone.state.account.state == .expired)
        #expect(!repository.canLike)
    }

    @Test func aTapWhileAChangeIsUnderWayDoesNothing() async throws {
        let setup = try await Self.signedIn { _ in (200, "{}") }
        let repository = setup.repository
        let first = Task { await repository.setLiked("video000001", true) }
        await Task.yield()
        #expect(await repository.setLiked("video000001", false) == .ignored)
        #expect(await first.value == .liked)
        #expect(repository.likes["video000001"] == .liked)
        #expect(Self.likeRequests(setup.server) == ["/youtubei/v1/like/like"])
        #expect(LikeChange.ignored.message == nil)
    }

    @Test func demoModeLikesWithoutAskingAnyone() async throws {
        let server = try StandaloneRepositoryTests.youtubeServer()
        let repository = Repository(youtube: FakeYouTube(), demo: true, defaults: freshDefaults(), directory: temporaryDirectory(),
                                    network: FixedNetwork(.offline), cookieVault: InMemoryCookieVault(), webSession: server.session)
        #expect(repository.canLike)
        repository.loadLike("video000001")
        #expect(await repository.setLiked("video000001", true) == .liked)
        #expect(repository.likes["video000001"] == .liked)
        #expect(await repository.setLiked("video000001", false) == .unliked)
        #expect(Self.likeRequests(server).isEmpty)
    }

    @Test func signedOutThereIsNothingToLikeWith() async throws {
        let setup = try StandaloneRepositoryTests.make()
        #expect(!setup.repository.canLike)
        setup.repository.loadLike("video000001")
        try await Task.sleep(for: .milliseconds(50))
        #expect(Self.likeRequests(setup.server).isEmpty)
        #expect(await setup.repository.setLiked("video000001", true) == .signedOut)
    }
}

/// Counts calls from any thread.
private final class Counter: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    func next() -> Int { lock.withLock { count += 1; return count } }
}
