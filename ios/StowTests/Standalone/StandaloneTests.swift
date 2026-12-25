import Foundation
import StowKit
import Testing
@testable import Stow

/// The app's side of following channels: the yt-dlp ops, the screens' texts and the sign-in's
/// user agent. Nothing here reaches YouTube.
@Suite struct FlatListingTests {
    @Test func parsesTheFlatOpsAnswer() throws {
        let answer = #"{"info":{"_type":"playlist","id":"UULV","entries":[{"id":"abc","live_status":"was_live"}]},"cookiesRejected":true}"#
        let listing = try YtDlpFlatListing.parse(Data(answer.utf8))
        #expect(listing.cookiesRejected)
        let info = try #require(try JSONSerialization.jsonObject(with: listing.json) as? [String: Any])
        #expect((info["entries"] as? [[String: Any]])?.first?["id"] as? String == "abc")
        #expect(try YtDlpFlatListing.parse(Data(#"{"info":{},"cookiesRejected":false}"#.utf8)).cookiesRejected == false)
        #expect(throws: YtDlpError.self) { try YtDlpFlatListing.parse(Data(#"{"info":null}"#.utf8)) }
    }

    @Test func theToolPassesListingsThrough() async throws {
        var fake = FakeYtDlp()
        fake.flatJSON[":ytsubs"] = Data(#"{"entries":[{"id":"aaaaaaaaaaa","title":"Sub","channel_id":"UCx","duration":300}]}"#.utf8)
        let tool = YtDlpTool(ytdlp: fake)
        let listing = try await tool.flatListing(":ytsubs", count: 150, cookies: URL(filePath: "/tmp/none.txt"))
        #expect(!listing.cookiesRejected)
        #expect(try YouTubeListing.parse(listing.json).map(\.id) == ["aaaaaaaaaaa"])
        fake.cookiesRejected = true
        let rejected = try await YtDlpTool(ytdlp: fake).flatListing(":ytsubs", count: 1, cookies: URL(filePath: "/tmp/none.txt"))
        #expect(rejected.cookiesRejected)
        // Without cookies there's nothing to reject.
        #expect(try await YtDlpTool(ytdlp: fake).flatListing(":ytsubs", count: 1, cookies: nil).cookiesRejected == false)
        try await YtDlpTool(ytdlp: FakeYtDlp()).markWatched(videoId: "aaaaaaaaaaa", cookies: URL(filePath: "/tmp/none.txt"))
        await #expect(throws: YtDlpError.self) {
            try await YtDlpTool(ytdlp: fake).markWatched(videoId: "aaaaaaaaaaa", cookies: URL(filePath: "/tmp/none.txt"))
        }
    }

    /// The real interpreter knows both ops (an input that isn't a URL fails before any network).
    @Test func pythonHasTheNewOps() async throws {
        for op in ["flat", "mark_watched"] {
            do {
                _ = try await PythonRuntime.shared.call(["op": op, "url": "notaurl", "count": 1])
                Issue.record("\(op) should fail on a non-URL")
            } catch let error as YtDlpError {
                let message = error.errorDescription ?? ""
                #expect(!message.contains("unknown request"), "\(op): \(message)")
                #expect(message.localizedCaseInsensitiveContains("url"), "\(op): \(message)")
            }
        }
    }
}

@Suite struct SignInTests {
    @Test func looksLikeMobileSafari() {
        #expect(SignInView.applicationName(systemVersion: "26.1") == "Version/26.1 Mobile/15E148 Safari/604.1")
        #expect(SignInView.applicationName(systemVersion: "17") == "Version/17.0 Mobile/15E148 Safari/604.1")
        #expect(SignInView.applicationName(systemVersion: "18.6.2") == "Version/18.6 Mobile/15E148 Safari/604.1")
    }

    @Test func spotsGooglesRefusal() {
        #expect(SignInView.isBlocked(url: URL(string: "https://accounts.google.com/v3/signin/rejected?x=1"), title: nil))
        #expect(SignInView.isBlocked(url: URL(string: "https://accounts.google.com/signin/rejected"), title: nil))
        #expect(SignInView.isBlocked(url: nil, title: "This browser or app may not be secure"))
        #expect(!SignInView.isBlocked(url: URL(string: "https://accounts.google.com/v3/signin/identifier"), title: "Sign in - Google Accounts"))
    }

    @Test func googlesLoginGoesOnThroughYouTubesSignInStep() throws {
        let login = try #require(URLComponents(url: SignInView.loginURL, resolvingAgainstBaseURL: false))
        #expect(login.host == "accounts.google.com")
        #expect(login.queryItems?.first { $0.name == "continue" }?.value
                == "https://m.youtube.com/signin?action_handle_signin=true&app=m&next=https%3A%2F%2Fm.youtube.com%2F")
        #expect(login.queryItems?.count == 3)
        #expect(SignInView.passiveURL.absoluteString == SignInView.loginURL.absoluteString + "&passive=true")
    }

    @Test func aYouTubePageSignedInToGoogleOnlyGoesThroughYouTubesSignIn() {
        func needs(_ url: String, loading: Bool = false, loginInfo: Bool = false, google: Bool = true) -> Bool {
            SignInView.needsYouTubeSignIn(url: URL(string: url), isLoading: loading, hasLoginInfo: loginInfo, hasGoogleSession: google)
        }
        #expect(needs("https://m.youtube.com/"))
        #expect(needs("https://www.youtube.com/?app=desktop"))
        #expect(!needs("https://m.youtube.com/", loading: true))
        #expect(!needs("https://m.youtube.com/", loginInfo: true))
        #expect(!needs("https://m.youtube.com/", google: false))
        #expect(!needs("https://m.youtube.com/signin?action_handle_signin=true"))
        #expect(!needs("https://accounts.google.com/ServiceLogin"))
        #expect(!needs("https://accounts.youtube.com/accounts/SetSID"))
    }

    @Test func signedInGoesToAPageWithoutYouTubesScripts() {
        func quiet(_ url: String, _ session: Bool = true) -> String? { SignInView.quietPage(url: URL(string: url), hasSession: session)?.absoluteString }
        #expect(quiet("https://www.youtube.com/") == "https://www.youtube.com/robots.txt")
        #expect(quiet("https://m.youtube.com/?app=m") == "https://m.youtube.com/robots.txt")
        // Google's steps that set the session load as they are.
        #expect(quiet("https://www.youtube.com/signin?action_handle_signin=true") == nil)
        #expect(quiet("https://accounts.youtube.com/accounts/SetSID") == nil)
        #expect(quiet("https://accounts.google.com/ServiceLogin") == nil)
        // No session yet, or already there.
        #expect(quiet("https://www.youtube.com/", false) == nil)
        #expect(quiet("https://www.youtube.com/robots.txt") == nil)
    }

    @Test func doneOnlyForANewSession() {
        // The Mac's rule: youtube.com, loaded, with a session.
        #expect(SignInView.isSignedIn(host: "www.youtube.com", isLoading: false, fingerprint: "a", before: nil))
        #expect(SignInView.isSignedIn(host: "m.youtube.com", isLoading: false, fingerprint: "a", before: nil))
        #expect(!SignInView.isSignedIn(host: "www.youtube.com", isLoading: true, fingerprint: "a", before: nil))
        #expect(!SignInView.isSignedIn(host: "accounts.google.com", isLoading: false, fingerprint: "a", before: nil))
        #expect(!SignInView.isSignedIn(host: "www.youtube.com", isLoading: false, fingerprint: nil, before: nil))
        // After YouTube refused one: that session doesn't count again, a new one does.
        #expect(!SignInView.isSignedIn(host: "www.youtube.com", isLoading: false, fingerprint: "a", before: "a"))
        #expect(SignInView.isSignedIn(host: "www.youtube.com", isLoading: false, fingerprint: "b", before: "a"))
    }

    @Test func accountRows() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let locale = Locale(identifier: "en_US")
        let since = Date(timeIntervalSince1970: 1_796_256_000) // 3 Dec 2026
        #expect(AccountText.row(.signedOut) == "Not signed in. Optional: for Home, Subscriptions and members-only videos.")
        #expect(AccountText.row(StandaloneAccount(state: .expired)) == "YouTube signed you out. Sign in again.")
        let file = AccountText.row(StandaloneAccount(state: .signedIn, since: since, source: .file), calendar: calendar, locale: locale)
        #expect(file.hasPrefix("Signed in · since "))
        #expect(file.contains("Dec"))
        #expect(file.hasSuffix(" · from a cookies.txt file"))
        #expect(!AccountText.row(StandaloneAccount(state: .signedIn, since: since, source: .web)).contains("cookies.txt"))
    }

    @Test func checkStatusFooter() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let record = CheckRecord(trigger: "tick", startedAt: now.addingTimeInterval(-250), finishedAt: now.addingTimeInterval(-240),
                                 channelsChecked: 23, errors: [])
        var status = CheckStatus(isChecking: false, lastCheck: record, channelErrors: [:], backoffUntil: nil, failedCheckStreak: 0,
                                 channelCount: 23, lastReadAt: record.finishedAt)
        #expect(AccountText.checkStatus(status, now: now) == "Checked 4 min ago · 23 channels")
        status.channelErrors = ["UCa": "Channel not found", "UCb": "Channel not found"]
        #expect(AccountText.checkStatus(status, now: now) == "Checked 4 min ago · 23 channels · 2 channels had errors")
        status.failedCheckStreak = 3
        status.lastCheck?.errors = ["A: uploads failed: offline"]
        #expect(AccountText.checkStatus(status, now: now) == "Checks are failing: A: uploads failed: offline")
    }

    @Test func checkStatusSaysWhenTheChannelsWereLastRead() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        // Only a seed (a channel just added): no check yet, but the channels were read.
        var status = CheckStatus(isChecking: false, lastCheck: nil, channelErrors: [:], backoffUntil: nil, failedCheckStreak: 0,
                                 channelCount: 1, lastReadAt: now.addingTimeInterval(-20))
        #expect(AccountText.checkStatus(status, now: now) == "Checked just now · 1 channel")
        // An hour-old check, then a seed 2 minutes ago.
        status.lastCheck = CheckRecord(trigger: "tick", startedAt: now.addingTimeInterval(-3_700), finishedAt: now.addingTimeInterval(-3_600),
                                       channelsChecked: 1, errors: [])
        status.lastReadAt = now.addingTimeInterval(-120)
        #expect(AccountText.checkStatus(status, now: now) == "Checked 2 min ago · 1 channel")
        status.lastReadAt = nil
        status.lastCheck = nil
        #expect(AccountText.checkStatus(status, now: now) == "Not checked yet")
        // Nothing followed.
        status.channelCount = 0
        #expect(AccountText.checkStatus(status, now: now) == "Add channels to check them for new videos")
        status.isChecking = true
        #expect(AccountText.checkStatus(status, now: now) == "Add channels to check them for new videos")
    }

    @Test func checkStatusSaysWhenYouTubeCouldntBeReached() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let offline = CheckRecord(trigger: "tick", startedAt: now.addingTimeInterval(-40), finishedAt: now.addingTimeInterval(-30),
                                  channelsChecked: 23, errors: ["A: uploads failed: offline"], offline: true)
        var status = CheckStatus(isChecking: false, lastCheck: offline, channelErrors: ["UCa": "Channel not found"], backoffUntil: nil,
                                 failedCheckStreak: 1, channelCount: 23, lastReadAt: now.addingTimeInterval(-3_600))
        #expect(AccountText.checkStatus(status, now: now) == "Couldn't reach YouTube just now · 23 channels")
        status.lastCheck?.finishedAt = now.addingTimeInterval(-600)
        #expect(AccountText.checkStatus(status, now: now) == "Couldn't reach YouTube 10 min ago · 23 channels")
        // Read since (a seed): that's what it says.
        status.lastReadAt = now.addingTimeInterval(-60)
        #expect(AccountText.checkStatus(status, now: now) == "Checked 1 min ago · 23 channels · 1 channel had errors")
        // Never read at all.
        status.lastReadAt = nil
        #expect(AccountText.checkStatus(status, now: now) == "Couldn't reach YouTube 10 min ago · 23 channels")
    }
}

/// The shell on a repository with nothing followed.
@MainActor
@Suite struct StandaloneShellTests {
    let repository: Repository
    let shell: Shell

    init() {
        let directory = FileManager.default.temporaryDirectory.appending(path: "standalone-shell-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let suite = "standalone-shell-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        repository = Repository(youtube: SlowYouTube(), defaults: defaults, directory: directory,
                                cookieVault: InMemoryCookieVault())
        shell = Shell(repository: repository)
    }

    @Test func videoMenusCanFollow() {
        let actions = shell.actions
        #expect(actions.follow != nil)
        #expect(!actions.isFollowing("UCLA_DiR1FfKNvjuUpBHmylQ"))
        shell.follow("UCLA_DiR1FfKNvjuUpBHmylQ", title: "NASA")
        #expect(repository.followedIds == ["UCLA_DiR1FfKNvjuUpBHmylQ"])
        #expect(shell.actions.isFollowing("UCLA_DiR1FfKNvjuUpBHmylQ"))
        #expect(shell.toast?.message == "Following NASA")
        shell.unfollow("UCLA_DiR1FfKNvjuUpBHmylQ")
        #expect(repository.followedIds.isEmpty)
        #expect(shell.toast?.message == "Removed NASA")
    }

    @Test func refreshMessages() {
        #expect(Shell.refreshMessage(.done) == "Up to date")
        #expect(Shell.refreshMessage(.youtubeFailed) == "Couldn't reach YouTube. Check the connection.")
        #expect(Shell.refreshMessage(.slowedDown) == "YouTube asked Stow to slow down. It'll try again later.")
        #expect(Shell.refreshMessage(.failed) == "Couldn't reach YouTube. Check the connection.")
    }

    @Test func launchRoutesOpenTheAccountAndChannels() {
        LaunchRoutes.apply(to: shell, repository: repository, arguments: ["Stow", "-open", "account,channels-manage,import,add-channel"])
        #expect(shell.homePath == [.account, .channelsManage, .importChannels])
        #expect(shell.addingChannel)
    }
}
