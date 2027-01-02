import Observation
import StowKit
import SwiftUI

/// The app's tabs.
enum AppTab: Hashable {
    case home, subscriptions, downloads, you
}

/// Screens pushed on a tab's navigation stack (Android MainActivity's routes).
enum Route: Hashable {
    /// A channel's page (UI/Channel).
    case channel(String)
    /// Everything you watched, by day (UI/You).
    case history
    /// Settings › Channel groups.
    case groups
    /// One group, to rename, fill or delete.
    case group(String)
    /// A playlist (UI/Library).
    case playlist(String)
    /// Search all of YouTube (UI/Search).
    case search
    case settings
    /// Settings on one of its tabs (`-open settings:downloads`).
    case settingsTab(SettingsTab)
    /// Settings › Video size, with its preview (UI/Settings).
    case videoSize
    /// Settings › Video titles: original or English (UI/Settings).
    case videoTitles
    /// Your week: time watched (UI/Settings).
    case report
    /// The yt-dlp self-test, for checking a build.
    case ytdlp
    /// Settings on its Account tab: the YouTube sign-in, the channels and the groups.
    case account
    /// The followed channels, to order and remove (UI/Channels).
    case channelsManage
    /// Pick channels from the account's YouTube subscriptions.
    case importChannels
}

/// What to play: a video and the list it plays within (the rest is up next).
struct PlaybackRequest: Identifiable, Equatable {
    let id = UUID()
    /// Video ids in order, the started one among them.
    var queue: [String]
    var startId: String
}

struct Toast: Identifiable, Equatable {
    let id = UUID()
    var message: String
}

/// The app's navigation and the things any screen can ask of it: open a route, play a video,
/// show a short message, and the sheets and dialogs that belong to no one screen (add a channel
/// to a group, new group, a long download's size, save to playlist).
@MainActor
@Observable
final class Shell {
    let repository: Repository

    var tab: AppTab = .home
    var homePath: [Route] = []
    var subscriptionsPath: [Route] = []
    var downloadsPath: [Route] = []
    var youPath: [Route] = []
    /// Counts the times the Downloads list should drop a selection under way: its tab tapped again,
    /// left for another tab, or reset. A counter rather than a flag, so the screen sees each one
    /// (with `onChange`) even if it was off screen when it happened.
    private(set) var downloadsReset = 0
    /// Counts the taps on each tab while its first screen was already showing: that screen goes
    /// back to the top, or refreshes there (see `TabTapRules`).
    private(set) var tabTaps: [AppTab: Int] = [:]

    /// What the player was asked to play (it plays within the queue from there); nil when the
    /// player is closed. Setting it plays; setting nil closes the player.
    var playback: PlaybackRequest?
    /// The watch page is open; otherwise the mini player shows above the tabs (while `playback` is set).
    var playerExpanded = false
    /// The mini player is up above the tabs.
    var showsMiniPlayer: Bool { playback != nil && !playerExpanded }
    private(set) var toast: Toast?

    /// "Add channel to a group" is open for this channel.
    var grouping: GroupChannel?
    /// "New group" is asking for a name.
    var namingNewGroup = false
    /// A long video's size is shown before it downloads.
    var sizing: VideoItem?
    /// "Save to playlist" is open for this video.
    var saving: VideoItem?
    /// The update sheet (release notes, "Update in SideStore") is open for this release.
    var update: AppUpdate?
    /// The web login to YouTube is open.
    var signingIn = false
    /// The cookies.txt picker is open.
    var importingCookies = false
    /// "Add a channel" (URL, @handle or channel ID) is open.
    var addingChannel = false

    @ObservationIgnored private var toastTask: Task<Void, Never>?

    init(repository: Repository) {
        self.repository = repository
    }

    // Navigation

    /// Pushes a screen on the current tab.
    func open(_ route: Route) {
        switch tab {
        case .home: homePath.append(route)
        case .subscriptions: subscriptionsPath.append(route)
        case .downloads: downloadsPath.append(route)
        case .you: youPath.append(route)
        }
    }

    func back() {
        switch tab {
        case .home: _ = homePath.popLast()
        case .subscriptions: _ = subscriptionsPath.popLast()
        case .downloads: _ = downloadsPath.popLast()
        case .you: _ = youPath.popLast()
        }
    }

    /// Tapping the tab you're on goes back to its first screen; there already, it takes the list
    /// to the top, as in the YouTube app.
    func select(_ newTab: AppTab) {
        if newTab == tab {
            let atRoot = path(newTab).isEmpty
            popToRoot(newTab)
            if atRoot { tabTaps[newTab, default: 0] += 1 }
        } else if tab == .downloads {
            downloadsReset += 1
        }
        tab = newTab
    }

    /// Goes to a tab's first screen from elsewhere (You › "Your downloads"), whatever was left
    /// pushed on it.
    func selectRoot(_ newTab: AppTab) {
        popToRoot(newTab)
        select(newTab)
    }

    private func path(_ tab: AppTab) -> [Route] {
        switch tab {
        case .home: homePath
        case .subscriptions: subscriptionsPath
        case .downloads: downloadsPath
        case .you: youPath
        }
    }

    private func popToRoot(_ tab: AppTab) {
        switch tab {
        case .home: homePath = []
        case .subscriptions: subscriptionsPath = []
        case .downloads:
            downloadsPath = []
            downloadsReset += 1
        case .you: youPath = []
        }
    }

    /// Opens a channel's page; from the watch page, it shrinks into the mini player first, like YouTube.
    func openChannel(_ id: String) {
        guard !id.isEmpty else { return }
        playerExpanded = false
        open(.channel(id))
    }

    /// Stops playing and closes the player.
    func closePlayer() {
        playback = nil
        playerExpanded = false
    }

    /// The app's player (AppServices connects it).
    @ObservationIgnored weak var player: PlaybackController?

    // Messages

    /// Likes the video on YouTube (or takes the like back) and says what came of it.
    func setLiked(_ item: VideoItem, _ liked: Bool) {
        Task {
            if let message = await repository.setLiked(item.id, liked).message { notify(message) }
        }
    }

    func notify(_ message: String) {
        toastTask?.cancel()
        // Slides up and slows into place; fades away where it is (see ToastHost).
        withAnimation(Motion.enter) { toast = Toast(message: message) }
        toastTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled else { return }
            withAnimation(Motion.exit) { self?.toast = nil }
        }
    }

    // Playing

    /// Plays within the list you're looking at: under Downloads every download in its order,
    /// elsewhere every downloaded video, newest first. A video that isn't downloaded streams on its own.
    func play(_ item: VideoItem) {
        let context: [VideoItem]
        if !item.isPlayable {
            context = [item]
        } else if tab == .downloads {
            context = Feeds.sorted(repository.downloadItems.filter(\.isPlayable), by: repository.prefs.downloadSort)
        } else {
            context = repository.feed.filter(\.isPlayable)
        }
        // A download only in YouTube's feeds isn't in those lists: it plays first, then the rest, as on Android.
        play(context.contains { $0.id == item.id } ? context : [item] + context, start: item)
    }

    /// Plays `item` with `list` as the queue (the item is added when it isn't in it).
    func play(_ list: [VideoItem], start item: VideoItem) {
        var ids = list.map(\.id)
        if !ids.contains(item.id) { ids = [item.id] }
        playback = PlaybackRequest(queue: ids, startId: item.id)
        playerExpanded = true
    }

    // Actions

    /// The app's video actions (see `VideoActions`).
    var actions: VideoActions {
        VideoActions(
            play: { [weak self] in self?.play($0) },
            download: { [weak self] in self?.download($0) },
            delete: { [weak self] in self?.delete($0) },
            setWatched: { [weak self] item, watched in
                self?.repository.setWatched(item.id, watched)
                self?.notify(watched ? tr("Marked as watched") : tr("Marked as unwatched"))
            },
            saveToPlaylist: { [weak self] in self?.saving = $0 },
            openChannel: { [weak self] in self?.openChannel($0) },
            notify: { [weak self] in self?.notify($0) },
            addToGroup: { [weak self] item in
                self?.grouping = GroupChannel(id: item.video.channelId, title: item.video.channelTitle)
            },
            follow: { [weak self] item in self?.follow(item.video.channelId, title: item.video.channelTitle) },
            isFollowing: { [weak self] in self?.repository.followedIds.contains($0) ?? false },
            playNext: { [weak self] in self?.queue($0, next: true) },
            addToQueue: { [weak self] in self?.queue($0, next: false) }
        )
    }

    /// Follows a channel (from a video's menu or its page) and checks it.
    func follow(_ channelId: String, title: String, avatarURL: String? = nil) {
        guard !channelId.isEmpty else { return }
        if repository.standalone.follow(ChannelInfo(id: channelId, title: title, avatarURL: avatarURL)) {
            notify(tr("Following %@", title))
        }
    }

    /// Unfollows (downloads stay).
    func unfollow(_ channelId: String) {
        let title = repository.standalone.channels.first { $0.id == channelId }?.title ?? repository.channelTitle(channelId)
        repository.unfollow(channelId)
        notify(tr("Removed %@", title))
    }

    /// Long videos (past streams especially) can be gigabytes: their size is shown first.
    func download(_ item: VideoItem) {
        if item.durationMs >= Repository.longVideoMs && item.state != .failed {
            sizing = item
        } else {
            let retrying = item.state == .failed
            repository.download(item)
            notify(retrying ? tr("Retrying download") : tr("Downloading"))
        }
    }

    func delete(_ item: VideoItem) {
        if playback != nil, player?.currentId == item.id { closePlayer() }
        repository.deleteDownload(item.id)
        notify(item.isPlayable ? tr("Deleted from downloads") : tr("Download canceled"))
    }

    /// Pull to refresh: reads YouTube's Home and Subscriptions, and checks the channels.
    func refresh() async {
        notify(Self.refreshMessage(await repository.pullToRefresh()))
    }

    static func refreshMessage(_ result: RefreshResult) -> String {
        switch result {
        case .done: tr("Up to date")
        case .failed, .youtubeFailed: tr("Couldn't reach YouTube. Check the connection.")
        case .slowedDown: tr("YouTube asked Stow to slow down. It'll try again later.")
        }
    }

    // Groups

    var groupActions: GroupActions {
        GroupActions(repository: repository, notify: { [weak self] in self?.notify($0) })
    }
}

/// What the group screens can do (the Repository's group functions).
/// A group holds only followed channels: adding one that isn't followed follows it
/// ("Following … too").
@MainActor
struct GroupActions {
    let repository: Repository
    var notify: (String) -> Void = { _ in }

    @discardableResult
    func create(_ name: String, with channel: GroupChannel? = nil) -> ChannelGroup {
        let (group, followed) = repository.createGroupFollowing(name, with: channel)
        if followed, let channel { notify(tr("Added to %@. Following %@ too", group.name, channel.title)) }
        return group
    }
    func rename(_ id: String, to name: String) { repository.renameGroup(id, to: name) }
    func delete(_ id: String) { repository.deleteGroup(id) }
    /// True when the phone started following the channel (the caller's toast says so).
    @discardableResult
    func set(_ groupId: String, channel: GroupChannel, included: Bool) -> Bool {
        repository.setInGroup(groupId, channel: channel, included: included)
    }
    func move(_ id: String, by offset: Int) { repository.moveGroup(id, by: offset) }
}
