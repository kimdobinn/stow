import Foundation
import StowKit
import Testing
@testable import Stow

/// Answers the direct request in-process.
nonisolated private final class PlayerStub: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var answers: [String: String] = [:]
    static func session(_ answer: String) -> URLSession {
        let key = UUID().uuidString
        answers[key] = answer
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PlayerStub.self]
        configuration.httpAdditionalHeaders = ["X-Stub": key]
        return URLSession(configuration: configuration)
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let answer = Self.answers[request.value(forHTTPHeaderField: "X-Stub") ?? ""] ?? ""
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

@Suite(.serialized) struct DirectStreamFallbackTests {
    private static let direct = "https://manifest.googlevideo.com/direct/index.m3u8"
    private static let ok = #"{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"aaaaaaaaaaa"},"streamingData":{"hlsManifestUrl":"\#(direct)"}}"#
    private static let refused = #"{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you’re not a bot"}}"#

    private func video(members: Bool = false) -> Video {
        Video(id: "aaaaaaaaaaa", channelId: "UCa", channelTitle: "A", title: "T", publishedAt: nil, thumbnailURL: nil, isMembersOnly: members)
    }

    @Test func theDirectAnswerWhenThereIsOneElseYtDlps() async throws {
        let ytdlp = try await YtDlpTool(ytdlp: FakeYtDlp()).stream(video(), cookies: nil).url.absoluteString
        #expect(ytdlp != Self.direct)
        let tool = YtDlpTool(ytdlp: FakeYtDlp(), direct: DirectStream(session: PlayerStub.session(Self.ok)))
        #expect(try await tool.stream(video(), cookies: nil).url.absoluteString == Self.direct)
        // A stream that stopped working, and members-only videos, go to yt-dlp straight away.
        #expect(try await tool.streamAgain(video(), cookies: nil).url.absoluteString == ytdlp)
        #expect(try await tool.stream(video(members: true), cookies: nil).url.absoluteString == ytdlp)
        #expect(tool.streamsRefusedAt == nil)

        let turnedAway = YtDlpTool(ytdlp: FakeYtDlp(), direct: DirectStream(session: PlayerStub.session(Self.refused)))
        #expect(try await turnedAway.stream(video(), cookies: nil).url.absoluteString == ytdlp)
        // yt-dlp got through: looking ahead goes on.
        #expect(turnedAway.streamsRefusedAt == nil)

        // Both refused: that counts, for a while.
        var blocked = FakeYtDlp()
        blocked.failure = .failed("ERROR: Sign in to confirm you’re not a bot")
        let stopped = YtDlpTool(ytdlp: blocked, direct: DirectStream(session: PlayerStub.session(Self.refused)))
        await #expect(throws: YtDlpError.self) { _ = try await stopped.stream(video(), cookies: nil) }
        #expect(stopped.streamsRefusedAt != nil)
    }
}
