import Foundation

/// GETs against youtube.com. Uses its own ephemeral session that keeps no cookies, so nothing
/// leaks into (or out of) the signed-in web data store; only FeedPageReader sends the account's.
enum YouTubeHTTP {
    struct Response: Sendable {
        var data: Data
        var status: Int
        /// Where the redirects ended up.
        var url: URL?
    }

    /// Skips the EU consent page.
    static let consentCookie = "SOCS=CAI"

    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.httpCookieStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 30
        return URLSession(configuration: configuration)
    }()

    /// Returns the body and status code; throws `.network` only for transport failures.
    static func get(_ url: URL) async throws -> (data: Data, status: Int) {
        let response = try await get(url, cookie: consentCookie)
        return (response.data, response.status)
    }

    /// The same with `cookie` as the Cookie header.
    static func get(_ url: URL, cookie: String) async throws -> Response {
        var request = URLRequest(url: url)
        request.httpShouldHandleCookies = false
        // A desktop browser UA gets the full page with og: tags.
        request.setValue("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                         forHTTPHeaderField: "User-Agent")
        request.setValue("en-US,en;q=0.9", forHTTPHeaderField: "Accept-Language")
        request.setValue(cookie, forHTTPHeaderField: "Cookie")
        do {
            let (data, response) = try await session.data(for: request)
            return Response(data: data, status: (response as? HTTPURLResponse)?.statusCode ?? 0, url: response.url)
        } catch let error as URLError where error.code == .cancelled {
            throw CancellationError()
        } catch {
            throw StowError.network(error.localizedDescription)
        }
    }
}
