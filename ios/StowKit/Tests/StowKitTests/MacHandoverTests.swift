import Foundation
import Testing
@testable import StowKit

/// What the Mac shared, from memory.
final class FakeHandover: MacHandoverSource, @unchecked Sendable {
    private let lock = NSLock()
    private var _result: Result<MacHandover, MacHandoverError>
    private var _reads = 0
    private var _forgotten = false

    init(_ result: Result<MacHandover, MacHandoverError>) { _result = result }

    var result: Result<MacHandover, MacHandoverError> {
        get { lock.withLock { _result } }
        set { lock.withLock { _result = newValue } }
    }
    var reads: Int { lock.withLock { _reads } }
    var forgotten: Bool { lock.withLock { _forgotten } }

    func read() async throws -> MacHandover {
        try lock.withLock {
            _reads += 1
            return try _result.get()
        }
    }

    func forget() { lock.withLock { _forgotten = true } }
}

/// A phone an older version paired with the Mac, updated: it works on its own at once, and copies
/// the Mac's channels, groups and watched videos in the background.
@MainActor
@Suite struct MacHandoverTests {
    private static func video(_ id: String, channel: String = "UCmac") -> Video {
        Video(id: id, channelId: channel, channelTitle: channel, title: "Title of \(id)", publishedAt: Date(timeIntervalSince1970: 1_790_000_000),
              thumbnailURL: nil, isMembersOnly: false)
    }

    private static let shared = MacHandover(
        channels: [Channel(id: "UCmac", title: "Mac channel", handle: "@mac", avatarURL: "https://a", order: 0, recent: [video("recent00001"), video("recent00002")]),
                   Channel(id: "UCtwo", title: "Second", handle: nil, avatarURL: nil, order: 1, recent: [])],
        groups: [ChannelGroup(id: "g1", name: "Music", channels: [GroupChannel(id: "UCmac", title: "Mac channel")])],
        sentVideos: [video("sent0000001")], watched: ["recent00002", "sent0000001"])

    private static func paired() -> UserDefaults {
        let defaults = freshDefaults()
        defaults.set("mac", forKey: "appMode")
        defaults.set("stow-test", forKey: "pairedProject")
        defaults.set("a2V5", forKey: "pairingKey")
        return defaults
    }

    @Test func copiesTheMacsChannelsOnceAndForgetsThePairing() async throws {
        let source = FakeHandover(.success(Self.shared))
        let directory = temporaryDirectory()
        // From the paired days: a download that doesn't know its video, one that does, a place, a playlist, history.
        let local = LocalStore(directory: directory)
        local.update("sent0000001") { _ in LocalVideo(id: "sent0000001", state: .downloaded, fileName: "sent0000001.mp4", positionMs: 5000) }
        local.update("other000001") { _ in LocalVideo(id: "other000001", state: .downloaded, fileName: "other000001.mp4", video: Self.video("other000001")) }
        PositionStore(directory: directory).save("recent00001", positionMs: 60_000, durationMs: 600_000, video: Self.video("recent00001"))
        _ = PlaylistStore(directory: directory).create("Mine", firstVideo: "sent0000001")
        WatchHistory(directory: directory).record(Self.video("other000001"))

        let defaults = Self.paired()
        let setup = try StandaloneRepositoryTests.make(defaults: defaults, directory: directory, handover: source)
        let repository = setup.repository
        // Before the Mac's answer, nothing is missing that was here.
        #expect(repository.item("sent0000001")?.video.title == "Downloaded video")
        repository.start()
        #expect(await eventually { source.forgotten })
        #expect(repository.channels.map(\.id) == ["UCmac", "UCtwo"])
        #expect(repository.channel("UCmac")?.recent.map(\.id).sorted() == ["recent00001", "recent00002"])
        #expect(repository.groups.map(\.name) == ["Music"])
        #expect(repository.item("recent00002")?.watched == true && repository.item("recent00001")?.watched == false)
        #expect(repository.standalone.showsSignInPrompt)
        // The pairing is gone; what was on the phone isn't.
        #expect(defaults.object(forKey: "pairedProject") == nil && defaults.object(forKey: "pairingKey") == nil)
        #expect(repository.item("sent0000001")?.video.title == "Title of sent0000001")
        #expect(repository.item("sent0000001")?.watched == true)
        #expect(repository.local["sent0000001"]?.positionMs == 5000)
        #expect(Set(repository.downloadIds()) == ["sent0000001", "other000001"])
        #expect(repository.positions["recent00001"]?.positionMs == 60_000)
        #expect(repository.playlists.map(\.videoIds) == [["sent0000001"]])
        #expect(repository.history.map(\.id) == ["other000001"])

        // Once.
        repository.setActive(true)
        repository.setActive(false)
        let again = try StandaloneRepositoryTests.make(server: setup.server, defaults: defaults, directory: directory, handover: source)
        again.repository.start()
        #expect(await eventually { again.repository.standalone.state.lastCheck != nil })
        #expect(source.reads == 1)
        #expect(again.repository.channels.map(\.id) == ["UCmac", "UCtwo"])
    }

    @Test func whatIsFollowedHereAlreadyStays() async throws {
        let source = FakeHandover(.success(Self.shared))
        let setup = try StandaloneRepositoryTests.make(defaults: Self.paired(), handover: source)
        let repository = setup.repository
        repository.standalone.follow(ChannelInfo(id: "UChere", title: "Here", handle: "@h", avatarURL: "https://h"))
        repository.start()
        #expect(await eventually { source.forgotten })
        #expect(repository.channels.map(\.id) == ["UChere", "UCmac", "UCtwo"])
    }

    @Test func triesAgainWhenTheMacsDataCantBeReached() async throws {
        let source = FakeHandover(.failure(.unavailable("offline")))
        let defaults = Self.paired()
        let directory = temporaryDirectory()
        let first = try StandaloneRepositoryTests.make(defaults: defaults, directory: directory, handover: source)
        first.repository.start()
        // It works on its own meanwhile.
        #expect(await eventually { source.reads == 1 && first.repository.standalone.state.lastCheck != nil })
        #expect(defaults.string(forKey: "pairedProject") == "stow-test")
        #expect(!source.forgotten && !first.repository.standalone.showsSignInPrompt)

        source.result = .success(Self.shared)
        let second = try StandaloneRepositoryTests.make(server: first.server, defaults: defaults, directory: directory, handover: source)
        second.repository.start()
        #expect(await eventually { source.forgotten })
        #expect(source.reads == 2)
        #expect(second.repository.channels.count == 2)
        #expect(defaults.string(forKey: "pairedProject") == nil)
    }

    @Test func aPhoneTheMacDroppedJustForgets() async throws {
        let source = FakeHandover(.failure(.refused))
        let defaults = Self.paired()
        let setup = try StandaloneRepositoryTests.make(defaults: defaults, handover: source)
        setup.repository.start()
        #expect(await eventually { source.forgotten })
        #expect(defaults.string(forKey: "pairedProject") == nil)
        #expect(setup.repository.channels.isEmpty)
        #expect(!setup.repository.standalone.showsSignInPrompt)
    }

    @Test func onlyAPairedPhoneAsks() async throws {
        let source = FakeHandover(.success(Self.shared))
        // The Mac was picked at the welcome screen, but never paired.
        let defaults = freshDefaults()
        defaults.set("mac", forKey: "appMode")
        let setup = try StandaloneRepositoryTests.make(defaults: defaults, handover: source)
        setup.repository.start()
        #expect(await eventually { setup.repository.standalone.state.lastCheck != nil })
        // Nor do the samples, which leave the pairing alone.
        let paired = Self.paired()
        let demo = Repository(youtube: FakeYouTube(), demo: true, defaults: paired, directory: temporaryDirectory(),
                              network: FixedNetwork(.offline), macHandover: source)
        demo.start()
        demo.setActive(true)
        demo.setActive(false)
        #expect(source.reads == 0)
        #expect(paired.string(forKey: "pairedProject") == "stow-test")
    }
}

final class InMemoryMacPairingTokens: MacPairingTokenStore, @unchecked Sendable {
    private let lock = NSLock()
    private var tokens: MacPairingTokens?

    init(_ tokens: MacPairingTokens?) { self.tokens = tokens }

    func load() throws -> MacPairingTokens? { lock.withLock { tokens } }
    func save(_ tokens: MacPairingTokens?) { lock.withLock { self.tokens = tokens } }
}

/// Reading a (stubbed) Firestore.
@Suite struct FirestoreHandoverTests {
    private let prefix = "/v1/projects/stow-test/databases/(default)/documents"

    private func tokens(expiresIn seconds: TimeInterval = 3600) -> MacPairingTokens {
        MacPairingTokens(uid: "phone-uid", idToken: "id-token-1", refreshToken: "refresh-1", expiresAt: .now.addingTimeInterval(seconds))
    }

    private func source(_ server: StubServer, _ store: InMemoryMacPairingTokens) -> FirestoreHandover {
        FirestoreHandover(config: FirebaseConfig(projectId: "stow-test", apiKey: "test-api-key"), tokenStore: store, session: server.session)
    }

    @Test func readsChannelsGroupsAndWatchedAndWritesNothing() async throws {
        let channels = try fixture("channels-list.json"), videos = try fixture("videos-list.json"), shared = try fixture("shared-phone.json")
        let server = StubServer { request in
            switch request.path {
            case "\(prefix)/channels": (200, channels)
            case "\(prefix)/videos": (200, videos)
            case "\(prefix)/shared/phone": (200, shared)
            default: (404, "{}")
            }
        }
        let mac = try await source(server, InMemoryMacPairingTokens(tokens())).read()
        // In the Mac's order.
        #expect(mac.channels.map(\.title) == ["jawed", "Rick Astley"])
        let rick = mac.channels[1]
        #expect(rick.id == "UCuAXFkgsw1L7xaCfnd5JJOw" && rick.handle == "@RickAstleyYT")
        #expect(rick.avatarURL == "https://yt3.googleusercontent.com/rick=s176")
        #expect(rick.recent.map(\.id) == ["dQw4w9WgXcQ", "AC3Ejf7vPEY"])
        #expect(rick.recent[1].isMembersOnly && rick.recent[1].durationSeconds == 271)
        #expect(rick.recent[0].publishedAt == Date(timeIntervalSince1970: 1_256_453_853))
        #expect(rick.recent[1].publishedAt == Date(timeIntervalSince1970: 1_793_527_200))
        #expect(mac.groups.map(\.name) == ["Music", "Group"])
        #expect(mac.groups[0].channels.map(\.title) == ["Rick Astley", "UCnotitle"])
        #expect(mac.sentVideos.map(\.id) == ["dQw4w9WgXcQ", "lYBUbBu4W08"])
        #expect(mac.sentVideos[1].isPastStream && mac.sentVideos[1].durationSeconds == 5400)
        #expect(mac.watched == ["dQw4w9WgXcQ"])
        #expect(server.requests.count == 3)
        #expect(server.requests.allSatisfy { $0.method == "GET" && $0.headers["Authorization"] == "Bearer id-token-1" })
    }

    @Test func followsThePagesOfALongList() async throws {
        func channel(_ id: String, _ order: Int) -> String {
            #"{"name":"projects/x/databases/(default)/documents/channels/\#(id)","fields":{"title":{"stringValue":"\#(id)"},"order":{"integerValue":"\#(order)"}}}"#
        }
        let server = StubServer { request in
            guard request.path == "\(prefix)/channels" else { return (404, "{}") }
            return request.query["pageToken"] == ["next/1"] ? (200, #"{"documents":[\#(channel("UCb", 0))]}"#)
                : (200, #"{"documents":[\#(channel("UCa", 1))],"nextPageToken":"next/1"}"#)
        }
        // No videos, no groups: an empty answer, not a failure.
        #expect(try await source(server, InMemoryMacPairingTokens(tokens())).read().channels.map(\.id) == ["UCb", "UCa"])
    }

    @Test func anExpiredSignInIsRenewedFirst() async throws {
        let server = StubServer { request in
            if request.url.host() == "securetoken.googleapis.com" {
                return (200, #"{"id_token":"id-token-2","refresh_token":"refresh-2","expires_in":"3600","user_id":"phone-uid"}"#)
            }
            return request.headers["Authorization"] == "Bearer id-token-2" ? (200, "{}") : (401, "{}")
        }
        let store = InMemoryMacPairingTokens(tokens(expiresIn: 60))
        _ = try await source(server, store).read()
        #expect(server.requests.first?.bodyText == "grant_type=refresh_token&refresh_token=refresh%2D1")
        #expect(try store.load()?.refreshToken == "refresh-2")
    }

    @Test func tellsAPhoneTheMacDroppedFromTrouble() async throws {
        let denied = try fixture("permission-denied.json")
        let dropped = StubServer { _ in (403, denied) }
        await #expect(throws: MacHandoverError.refused) { _ = try await source(dropped, InMemoryMacPairingTokens(tokens())).read() }
        // No sign-in left to read with.
        await #expect(throws: MacHandoverError.refused) { _ = try await source(dropped, InMemoryMacPairingTokens(nil)).read() }
        // The user is gone from Firebase.
        let deleted = StubServer { _ in (400, #"{"error":{"message":"USER_NOT_FOUND"}}"#) }
        await #expect(throws: MacHandoverError.refused) { _ = try await source(deleted, InMemoryMacPairingTokens(tokens(expiresIn: 0))).read() }

        // Refused, but still a member; a server error; offline: worth another try.
        let hiccup = StubServer { request in
            request.path == "\(prefix)/members/phone-uid" ? (200, #"{"name":"x/members/phone-uid","fields":{}}"#) : (403, denied)
        }
        for server in [hiccup, StubServer { _ in (503, "{}") }, StubServer { _ in (StubServer.offline, "") }] {
            do {
                _ = try await source(server, InMemoryMacPairingTokens(tokens())).read()
                Issue.record("It should have failed")
            } catch MacHandoverError.unavailable {
            } catch {
                Issue.record("Not a retry: \(error)")
            }
        }
    }
}
