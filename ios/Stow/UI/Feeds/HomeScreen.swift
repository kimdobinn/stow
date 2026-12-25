import StowKit
import SwiftUI

/// Like YouTube's Home: what you were watching (Continue watching), then everything YouTube
/// recommends, from any channel. Chips after "All" are your channel groups: one shows only its
/// channels, newest first, ending in "You're all caught up". Long-press a group's chip to edit
/// it; "+" makes one.
struct HomeScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(UpdateChecker.self) private var updates
    @Environment(\.stowColors) private var colors
    @SceneStorage("home.group") private var groupId = ""
    @State private var showWatched = false

    var body: some View {
        let groups = repository.groups
        let group = groups.first { $0.id == groupId }
        let groupVideos = group.map(repository.groupVideos) ?? []
        let actions = shell.actions
        // Only on "All": a group's chip shows just its channels.
        let continuing = group == nil ? repository.continueWatching : []
        ScrollView {
            LazyVStack(spacing: 0) {
                UpdateBanner()
                AccountBanners()
                ChipRow {
                    // Another chip shows its feed at once, as on YouTube (no sliding cards).
                    Chip(label: tr("All"), selected: group == nil) { withoutAnimation { groupId = "" } }
                    ForEach(groups) { g in
                        Chip(label: g.name, selected: group?.id == g.id) {
                            withoutAnimation {
                                groupId = group?.id == g.id ? "" : g.id
                                showWatched = false
                            }
                        }
                        .contextMenu {
                            Button(tr("Edit group"), systemImage: "pencil") { shell.open(.group(g.id)) }
                        }
                    }
                    Chip(label: groups.isEmpty ? tr("New group") : "", selected: false, systemImage: "plus") {
                        shell.namingNewGroup = true
                    }
                    .accessibilityLabel(tr("New group"))
                }
                if let group {
                    groupFeed(group, videos: groupVideos, actions: actions)
                } else {
                    ContinueWatchingShelf(items: continuing)
                    allFeed(actions: actions)
                }
            }
            // A video marked watched leaves a group's feed and the cards below close the gap;
            // banners slide in and fold away instead of pushing the feed in one frame.
            .animation(Motion.standard, value: groupVideos.filter { !$0.watched }.map(\.id))
            // The shelf slides in when there's something to continue, and folds away with its last card.
            .animation(Motion.standard, value: continuing.isEmpty)
            .animation(Motion.standard, value: BannerKey(updates: updates.showsBanner,
                                                         expired: repository.standalone.showsExpiredBanner,
                                                         signIn: repository.standalone.showsSignInPrompt))
            .pullUpToRefresh(tab: .home) { await shell.refresh() }
        }
        .prefetchesStreams()
        .background(colors.background)
        .refreshable { await shell.refresh() }
        .navigationTitle(tr("Home"))
        .toolbar { TabToolbar(shell: shell) }
    }

    @ViewBuilder private func allFeed(actions: VideoActions) -> some View {
        let recommended = repository.recommended
        // YouTube's recommendations; your channels' newest until they're read, or signed out.
        let videos = recommended.isEmpty ? repository.everything.filter { !$0.watched } : recommended
        if videos.isEmpty && repository.followedIds.isEmpty {
            EmptyHome()
        } else {
            FeedVideos(items: videos, actions: actions)
            Text(videos.isEmpty ? tr("Nothing new yet. Pull down to check your channels.") : tr("That's everything for now. Pull up to check for new videos."))
                .font(.footnote)
                .foregroundStyle(colors.secondaryText)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 24)
                .padding(.vertical, 28)
        }
    }

    /// Which banners are up on top of the feed.
    private struct BannerKey: Equatable {
        var updates, expired, signIn: Bool
    }

    @ViewBuilder private func groupFeed(_ group: ChannelGroup, videos: [VideoItem], actions: VideoActions) -> some View {
        if group.channels.isEmpty {
            EmptyState(tr("“%@” has no channels yet.", group.name))
            Button(tr("Add channels")) { shell.open(.group(group.id)) }
                .font(.body.weight(.medium))
        } else {
            let watched = videos.filter(\.watched)
            FeedVideos(items: videos.filter { !$0.watched }, actions: actions)
            CaughtUp(what: tr("That's everything new from %@.", group.name), watchedCount: watched.count, showingWatched: showWatched) {
                withAnimation(Motion.standard) { showWatched.toggle() }
            }
            if showWatched {
                FeedVideos(items: watched, actions: actions)
            }
        }
    }
}

/// The end of a group's feed, instead of an endless one.
private struct CaughtUp: View {
    let what: String
    let watchedCount: Int
    let showingWatched: Bool
    let onToggle: () -> Void
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        // Read so the time updates as you watch.
        let _ = repository.stats.changes
        let todaySeconds = repository.stats.today().seconds
        VStack(spacing: 4) {
            Circle()
                .fill(StowGradient.linear)
                .frame(width: 60, height: 60)
                .overlay { Image(systemName: "checkmark").font(.system(size: 26, weight: .bold)).foregroundStyle(.white) }
                .padding(.bottom, 10)
                .accessibilityHidden(true)
            Text(tr("You're all caught up"))
                .font(.title3.weight(.semibold))
                .foregroundStyle(colors.text)
            Text(what)
                .font(.subheadline)
                .foregroundStyle(colors.secondaryText)
                .multilineTextAlignment(.center)
            Button(tr("Watched today: %@", Format.minutes(seconds: todaySeconds))) { shell.open(.report) }
                .font(.footnote)
                .foregroundStyle(colors.secondaryText)
                .padding(4)
            if watchedCount > 0 {
                Button(showingWatched ? tr("Hide watched videos") : tr("Show watched videos (%@)", watchedCount), action: onToggle)
                    .font(.body.weight(.medium))
                    .padding(.top, 8)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 32)
    }
}

/// The one-line banner after YouTube signed the phone out, and (after moving from the Mac) the card
/// suggesting a sign-in here.
private struct AccountBanners: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        let standalone = repository.standalone
        if standalone.showsExpiredBanner {
            HStack(spacing: 10) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(colors.destructive)
                Text(tr("YouTube signed you out."))
                    .font(.subheadline)
                    .foregroundStyle(colors.text)
                Spacer(minLength: 4)
                Button(tr("Sign in")) { shell.signingIn = true }
                    .font(.subheadline.weight(.semibold))
                Button(tr("Close"), systemImage: "xmark") { withAnimation(Motion.standard) { standalone.closeExpiredBanner() } }
                    .labelStyle(.iconOnly)
                    .font(.subheadline)
                    .foregroundStyle(colors.secondaryText)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(colors.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .motionTransition(.opacity.combined(with: .move(edge: .top)))
        } else if standalone.showsSignInPrompt {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Sign in to YouTube on this phone for Home, Subscriptions and members-only videos."))
                    .font(.subheadline)
                    .foregroundStyle(colors.text)
                HStack(spacing: 10) {
                    PillButton(label: tr("Sign in"), filled: true) { shell.signingIn = true }
                    PillButton(label: tr("Not now")) { withAnimation(Motion.standard) { standalone.closeSignInPrompt() } }
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(colors.raised, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .motionTransition(.opacity.combined(with: .move(edge: .top)))
        }
    }
}

/// Nothing followed: what to do first.
private struct EmptyHome: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "person.2.badge.plus")
                .font(.system(size: 40))
                .foregroundStyle(colors.secondaryText)
                .accessibilityHidden(true)
            Text(tr("Follow channels to see their new videos here"))
                .font(.title3.weight(.semibold))
                .foregroundStyle(colors.text)
                .multilineTextAlignment(.center)
            VStack(spacing: 10) {
                PillButton(label: tr("Add a channel"), systemImage: "plus", filled: true) { shell.addingChannel = true }
                if repository.standalone.isSignedIn {
                    PillButton(label: tr("Import from YouTube"), systemImage: "square.and.arrow.down") { shell.open(.importChannels) }
                }
                PillButton(label: tr("Search YouTube"), systemImage: "magnifyingglass") { shell.open(.search) }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 32)
        .padding(.vertical, 48)
    }
}
