import Foundation
import Security

// The iPhone app used to be paired with the Mac app through Firebase. It works on its own now, and
// everything in this folder is here for one thing: phones that still hold a pairing copy the Mac's
// channels, groups and watched videos once, then forget the pairing (`Repository.handOverIfNeeded`).
//
// It only reads, and nothing else in the app talks to Firebase. A later release can delete this
// folder, `Prefs`' pairing keys, Stow/Config/Firebase.plist and scripts/firebase-config.sh, once
// every phone has been updated.

/// What the Mac last shared with the phone.
public struct MacHandover: Equatable, Sendable {
    /// In the Mac's order, with their newest videos.
    public var channels: [Channel]
    public var groups: [ChannelGroup]
    /// The videos sent to the phone, for old downloads that don't know what they are.
    public var sentVideos: [Video]
    /// Ids of the videos watched on the Mac or marked watched there by a phone.
    public var watched: Set<String>

    public init(channels: [Channel] = [], groups: [ChannelGroup] = [], sentVideos: [Video] = [], watched: Set<String> = []) {
        self.channels = channels
        self.groups = groups
        self.sentVideos = sentVideos
        self.watched = watched
    }
}

public enum MacHandoverError: Error, Equatable {
    /// The phone isn't one of the Mac's any more (or its sign-in is gone): there's nothing to wait for.
    case refused
    /// No answer this time; the pairing stays, to try again.
    case unavailable(String)
}

/// Where the handover comes from (Firestore in the app, a fake in tests).
public protocol MacHandoverSource: Sendable {
    /// Reads everything, and writes nothing. Throws `MacHandoverError`.
    func read() async throws -> MacHandover
    /// Forgets this phone's sign-in to the Mac's project, on the phone only.
    func forget()
}

/// The Firebase project the app is built for (ios/Stow/Config/Firebase.plist: ProjectID, APIKey).
public struct FirebaseConfig: Hashable, Sendable {
    public var projectId: String
    public var apiKey: String

    public init(projectId: String, apiKey: String) {
        self.projectId = projectId
        self.apiKey = apiKey
    }

    /// Reads Firebase.plist from `bundle`; nil when the build has none.
    public static func load(from bundle: Bundle = .main, resource: String = "Firebase") -> FirebaseConfig? {
        guard let url = bundle.url(forResource: resource, withExtension: "plist"), let data = try? Data(contentsOf: url),
              let plist = try? PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any],
              let projectId = plist["ProjectID"] as? String, !projectId.isEmpty,
              let apiKey = plist["APIKey"] as? String, !apiKey.isEmpty
        else { return nil }
        return FirebaseConfig(projectId: projectId, apiKey: apiKey)
    }
}

/// The phone's anonymous Firebase user, as the paired versions kept it.
public struct MacPairingTokens: Codable, Hashable, Sendable {
    public var uid: String
    public var idToken: String
    public var refreshToken: String
    public var expiresAt: Date

    public init(uid: String, idToken: String, refreshToken: String, expiresAt: Date) {
        self.uid = uid
        self.idToken = idToken
        self.refreshToken = refreshToken
        self.expiresAt = expiresAt
    }
}

public protocol MacPairingTokenStore: Sendable {
    /// Nil when there are none. Throws when they can't be read now (the phone hasn't been unlocked yet).
    func load() throws -> MacPairingTokens?
    /// Nil removes them.
    func save(_ tokens: MacPairingTokens?)
}

/// The paired versions' Keychain item.
public struct KeychainMacPairingTokens: MacPairingTokenStore {
    let service: String

    public init(service: String = "dev.stow.ios.firebase") {
        self.service = service
    }

    private var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: "tokens"]
    }

    public func load() throws -> MacPairingTokens? {
        var query = self.query
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        switch SecItemCopyMatching(query as CFDictionary, &result) {
        case errSecSuccess: return (result as? Data).flatMap { try? JSONDecoder().decode(MacPairingTokens.self, from: $0) }
        case errSecItemNotFound: return nil
        case let status: throw MacHandoverError.unavailable("The Keychain answered \(status)")
        }
    }

    public func save(_ tokens: MacPairingTokens?) {
        SecItemDelete(query as CFDictionary)
        guard let tokens, let data = try? JSONEncoder().encode(tokens) else { return }
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
    }
}

/// Reads channels/, videos/ and shared/phone over Firestore's REST API, as the user the Mac paired.
public actor FirestoreHandover: MacHandoverSource {
    private let config: FirebaseConfig
    private let tokenStore: MacPairingTokenStore
    private let session: URLSession

    public init(config: FirebaseConfig, tokenStore: MacPairingTokenStore = KeychainMacPairingTokens(), session: URLSession? = nil) {
        self.config = config
        self.tokenStore = tokenStore
        if let session {
            self.session = session
        } else {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.httpShouldSetCookies = false
            configuration.timeoutIntervalForRequest = 30
            self.session = URLSession(configuration: configuration)
        }
    }

    public nonisolated func forget() { tokenStore.save(nil) }

    public func read() async throws -> MacHandover {
        guard let tokens = try tokenStore.load() else { throw MacHandoverError.refused }
        let current = try await renewed(tokens)
        do {
            let channels = try await list("channels", current).map(Self.channel).sorted { $0.channel.order < $1.channel.order }
            let videos = try await list("videos", current).compactMap(Self.sentVideo)
            let groups = try await get("shared/phone", current).map(Self.groups) ?? []
            let watched = channels.flatMap(\.watched) + videos.filter(\.watched).map(\.video.id)
            return MacHandover(channels: channels.map(\.channel), groups: groups, sentVideos: videos.map(\.video), watched: Set(watched))
        } catch MacHandoverError.refused {
            // A read can be refused for a moment: only a phone that isn't a member is refused for good.
            let member: Bool
            do { member = try await get("members/\(current.uid)", current) != nil } catch MacHandoverError.refused { member = false }
            throw member ? MacHandoverError.unavailable("Firestore refused a member's read") : MacHandoverError.refused
        }
    }

    // Requests (GETs, and the one POST that renews the sign-in)

    private var base: String { "https://firestore.googleapis.com/v1/projects/\(config.projectId)/databases/(default)/documents" }

    private func renewed(_ tokens: MacPairingTokens) async throws -> MacPairingTokens {
        // An ID token lasts an hour.
        if tokens.expiresAt.timeIntervalSinceNow > 5 * 60 { return tokens }
        var request = URLRequest(url: try url("https://securetoken.googleapis.com/v1/token", [("key", config.apiKey)]))
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data("grant_type=refresh_token&refresh_token=\(Self.escape(tokens.refreshToken))".utf8)
        let (data, status) = try await send(request)
        struct Response: Decodable {
            var id_token: String
            var refresh_token: String
            var expires_in: String?
        }
        guard status == 200, let response = try? JSONDecoder().decode(Response.self, from: data) else {
            // These say the user is gone for good; anything else may pass.
            let text = String(decoding: data, as: UTF8.self)
            let gone = ["TOKEN_EXPIRED", "USER_DISABLED", "USER_NOT_FOUND", "INVALID_REFRESH_TOKEN"].contains(where: text.contains)
            throw gone ? MacHandoverError.refused : MacHandoverError.unavailable("The sign-in wasn't renewed (HTTP \(status))")
        }
        let renewed = MacPairingTokens(uid: tokens.uid, idToken: response.id_token, refreshToken: response.refresh_token,
                                       expiresAt: .now.addingTimeInterval(TimeInterval(response.expires_in ?? "") ?? 3600))
        tokenStore.save(renewed)
        return renewed
    }

    /// Every document of a collection, following the pages.
    private func list(_ collection: String, _ tokens: MacPairingTokens) async throws -> [Document] {
        var documents: [Document] = []
        var pageToken: String?
        repeat {
            let page = try await json(collection, [("pageSize", "300")] + (pageToken.map { [("pageToken", $0)] } ?? []), tokens)
            documents += (page?["documents"] as? [Any] ?? []).compactMap(Document.init(json:))
            pageToken = (page?["nextPageToken"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        } while pageToken != nil
        return documents
    }

    /// Nil when the document doesn't exist.
    private func get(_ path: String, _ tokens: MacPairingTokens) async throws -> Document? {
        try await json(path, [], tokens).flatMap(Document.init(json:))
    }

    private func json(_ path: String, _ query: [(String, String)], _ tokens: MacPairingTokens) async throws -> [String: Any]? {
        var request = URLRequest(url: try url("\(base)/\(path)", query))
        request.setValue("Bearer \(tokens.idToken)", forHTTPHeaderField: "Authorization")
        let (data, status) = try await send(request)
        switch status {
        case 200:
            guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw MacHandoverError.unavailable("Firestore's answer for \(path) wasn't JSON")
            }
            return object
        case 404: return nil
        case 403: throw MacHandoverError.refused
        default: throw MacHandoverError.unavailable("Firestore answered HTTP \(status) for \(path)")
        }
    }

    private func send(_ request: URLRequest) async throws -> (Data, Int) {
        do {
            let (data, response) = try await session.data(for: request)
            return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
        } catch {
            throw MacHandoverError.unavailable(error.localizedDescription)
        }
    }

    private func url(_ base: String, _ query: [(String, String)]) throws -> URL {
        let text = query.map { "\($0.0)=\(Self.escape($0.1))" }.joined(separator: "&")
        guard let url = URL(string: text.isEmpty ? base : "\(base)?\(text)") else { throw MacHandoverError.unavailable("Bad URL") }
        return url
    }

    private static func escape(_ text: String) -> String {
        text.addingPercentEncoding(withAllowedCharacters: .alphanumerics.intersection(.init(charactersIn: "\0"..."\u{7f}"))) ?? text
    }

    // Documents

    /// A document's id and its fields as plain values: String, Bool, Int, Date, [Any], [String: Any].
    struct Document {
        var id: String
        var fields: [String: Any]

        init?(json: Any) {
            guard let object = json as? [String: Any], let name = object["name"] as? String else { return nil }
            id = String(name.split(separator: "/").last ?? "")
            fields = Self.plain(object["fields"] as? [String: Any] ?? [:])
        }

        private static func plain(_ fields: [String: Any]) -> [String: Any] { fields.compactMapValues(value) }

        /// Firestore's {"stringValue": "…"} and so on; nil for null and kinds the Mac doesn't write.
        private static func value(_ json: Any) -> Any? {
            guard let object = json as? [String: Any], let (kind, value) = object.first else { return nil }
            switch kind {
            case "stringValue": return value as? String
            case "booleanValue": return value as? Bool
            case "integerValue": return (value as? String).flatMap(Int.init)
            case "doubleValue": return (value as? Double).flatMap { $0.isFinite ? Int($0) : nil }
            case "timestampValue": return (value as? String).flatMap(date)
            case "arrayValue": return ((value as? [String: Any])?["values"] as? [Any] ?? []).compactMap(Self.value)
            case "mapValue": return plain((value as? [String: Any])?["fields"] as? [String: Any] ?? [:])
            default: return nil
            }
        }

        /// RFC 3339 with any number of fractional digits (whole seconds are enough here).
        private static func date(_ text: String) -> Date? {
            let whole = text.replacing(/\.\d+/, with: "")
            return try? Date(whole, strategy: .iso8601)
        }
    }

    private static func video(id: String, _ fields: [String: Any], channelId: String, channelTitle: String) -> Video {
        Video(id: id, channelId: channelId, channelTitle: channelTitle, title: fields["title"] as? String ?? id,
              publishedAt: fields["publishedAt"] as? Date, thumbnailURL: fields["thumbnailURL"] as? String,
              isMembersOnly: fields["isMembersOnly"] as? Bool ?? false, liveStatus: fields["liveStatus"] as? String,
              durationSeconds: fields["duration"] as? Int)
    }

    private static func channel(_ document: Document) -> (channel: Channel, watched: [String]) {
        let fields = document.fields
        let title = fields["title"] as? String ?? document.id
        let entries = (fields["recent"] as? [Any] ?? []).compactMap { $0 as? [String: Any] }.filter { $0["id"] is String }
        let recent = entries.map { video(id: $0["id"] as! String, $0, channelId: document.id, channelTitle: title) }
        return (Channel(id: document.id, title: title, handle: fields["handle"] as? String, avatarURL: fields["avatarURL"] as? String,
                        order: fields["order"] as? Int ?? 0, recent: recent),
                entries.filter { $0["watched"] as? Bool == true }.map { $0["id"] as! String })
    }

    private static func sentVideo(_ document: Document) -> (video: Video, watched: Bool)? {
        let fields = document.fields
        guard fields["title"] is String else { return nil }
        return (video(id: document.id, fields, channelId: fields["channelId"] as? String ?? "", channelTitle: fields["channelTitle"] as? String ?? ""),
                fields["watched"] as? Bool ?? false)
    }

    private static func groups(_ document: Document) -> [ChannelGroup] {
        (document.fields["groups"] as? [Any] ?? []).compactMap { value in
            guard let group = value as? [String: Any], let id = group["id"] as? String else { return nil }
            let channels = (group["channels"] as? [Any] ?? []).compactMap { value -> GroupChannel? in
                guard let channel = value as? [String: Any], let id = channel["id"] as? String else { return nil }
                return GroupChannel(id: id, title: channel["title"] as? String ?? id)
            }
            return ChannelGroup(id: id, name: group["name"] as? String ?? "Group", channels: channels)
        }
    }
}
