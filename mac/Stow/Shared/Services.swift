import Foundation

// Module boundaries. FROZEN: request changes from the architect.
// Core depends only on these protocols; concrete types are wired up in StowApp.

/// Implemented by YouTube/YouTubeClient. Stateless; safe to call from any context.
protocol YouTubeService: Sendable {
    /// Resolves a channel URL (any youtube.com/channel|@|c|user form), "@handle",
    /// bare handle or "UC..." id.
    /// Throws `.invalidChannelInput`, `.channelNotFound`, `.network`.
    func resolveChannel(input: String) async throws -> ChannelInfo

    /// Public long-form uploads (UULF RSS playlist), newest first. No Shorts.
    func fetchPublicVideos(channelId: String) async throws -> [Video]

    /// Members-only long-form uploads (UUMF playlist via yt-dlp --cookies; UUMO would also
    /// list members-only Shorts), newest first, at most 10. Returns no videos when the channel
    /// has no members playlist. When YouTube rejects the cookies but still lists the playlist,
    /// returns the videos with `cookiesRejected` set. Throws `.authExpired` when the rejection
    /// made the run fail, `.notSignedIn` when `cookiesFile` is missing, `.network`,
    /// `.toolNotFound`, `.processFailed`, `.timedOut`.
    func fetchMembersVideos(channelId: String, cookiesFile: URL) async throws -> MembersFeed

    /// Finished public live streams (the channel's Live tab), newest first, at most 15, with
    /// `liveStatus = .wasLive` and their length. Returns none when the channel has no Live tab.
    func fetchPastStreams(channelId: String) async throws -> [Video]

    /// Finished members-only live streams (UUMV), newest first, at most 10; throws like
    /// `fetchMembersVideos`.
    func fetchMembersStreams(channelId: String, cookiesFile: URL) async throws -> MembersFeed

    /// The signed-in account's watch history (youtube.com/feed/history via yt-dlp), most
    /// recently watched first, at most `limit` video ids. Throws like `fetchMembersVideos`.
    func fetchWatchHistory(cookiesFile: URL, limit: Int) async throws -> WatchHistory

    /// Adds the video to the account's watch history (yt-dlp --mark-watched). Throws
    /// `.processFailed` when the video is unavailable, otherwise like `fetchMembersVideos`.
    func markWatched(videoId: String, cookiesFile: URL) async throws

    /// The first page of the account's YouTube Home or Subscriptions: one page request with the
    /// cookies (about a second). Long-form videos only, never empty. Throws `.slowDown` on 429 and
    /// 5xx, `.network` when YouTube can't be reached, `.notSignedIn` without `cookiesFile`,
    /// `.authExpired` when the page is a signed-out one, `.parse` when it can't be read.
    func fetchFeedPage(_ feed: AccountFeedKind, cookiesFile: URL) async throws -> [FeedVideo]

    /// The same feed through yt-dlp (:ytrec / :ytsubs), slower but deeper, at most `limit`
    /// videos. Throws like `fetchMembersVideos`.
    func fetchAccountFeed(_ feed: AccountFeedKind, cookiesFile: URL, limit: Int) async throws -> [FeedVideo]

    /// Whether the signed-in account's membership level can watch the members-only video.
    /// Throws when the lookup fails without saying.
    func memberAccess(videoId: String, cookiesFile: URL) async throws -> MemberAccess
}

/// What YouTube itself shows the account.
enum AccountFeedKind: String, CaseIterable, Sendable {
    /// Its recommendations.
    case home
    /// The newest videos of every channel subscribed to on YouTube.
    case subscriptions
}

/// A video in a YouTube feed.
struct FeedVideo: Equatable, Sendable {
    var id: String
    var channelId: String
    var channelTitle: String
    var title: String
    /// Seconds.
    var duration: Double?
    var thumbnailURL: URL?
    var isMembersOnly: Bool
    var isLive: Bool
    /// A finished live stream.
    var wasLive: Bool = false
    /// Upload time (Unix seconds) when the feed says: approximate, from YouTube's "3 days ago".
    var timestamp: Double? = nil
}

struct WatchHistory: Sendable {
    /// Most recently watched first, no duplicates.
    var videoIds: [String]
    var cookiesRejected = false
}

struct MembersFeed: Sendable {
    var videos: [Video]
    /// yt-dlp warned that the cookies are no longer valid (the sign-in expired).
    var cookiesRejected = false
}

/// Implemented by Account/AccountManager.
@MainActor
protocol AccountService: AnyObject {
    /// Inspects the dedicated web data store. When signed in, re-exports
    /// `AppPaths.cookiesFile` (0600) so yt-dlp gets fresh cookies. Never returns `.expired`
    /// (only yt-dlp can detect that) or `.unknown`.
    func refresh() async -> SignInState

    /// Shows the sign-in window and returns once it closes (the window closes itself after a
    /// sign-in is detected). Returns true, after exporting cookies, only when the user signed in
    /// while the window was open; an existing (possibly expired) session doesn't count.
    func signIn() async -> Bool

    /// Clears the dedicated data store and deletes the cookies file.
    func signOut() async

    /// The signed-in user's subscriptions, in YouTube's order. Throws `.notSignedIn`.
    func fetchSubscriptions() async throws -> [ChannelInfo]
}
