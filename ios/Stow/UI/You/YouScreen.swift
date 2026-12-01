import StowKit
import SwiftUI

/// Like YouTube's You tab: who the phone is signed in as (or the Mac it's paired with), what you
/// watched lately, your playlists, and the way to your downloads, channels, time watched and
/// settings.
struct YouScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @State private var namingPlaylist = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                AccountHeader()
                HistoryShelf()
                SectionHeader("Playlists")
                playlistsRow
                YouRows()
                    .padding(.top, 20)
            }
            .padding(.bottom, 24)
        }
        .background(colors.background)
        .navigationTitle("You")
        .toolbar { TabToolbar(shell: shell) }
        .nameAlert("New playlist", isPresented: $namingPlaylist, confirm: "Create") { name in
            let playlist = repository.createPlaylist(name)
            shell.open(.playlist(playlist.id))
        }
    }

    private var playlistsRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 12) {
                NewPlaylistCard { namingPlaylist = true }
                ForEach(repository.playlists) { playlist in
                    PlaylistCard(playlist: playlist, cover: playlist.videoIds.lazy.compactMap(repository.item).first) {
                        shell.open(.playlist(playlist.id))
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 4)
        }
        // A new or deleted playlist slides the others along instead of jumping.
        .animation(Motion.standard, value: repository.playlists.map(\.id))
    }
}

/// The top of the tab: the YouTube sign-in on its own, or the Mac it's paired with.
private struct AccountHeader: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        Group {
            if repository.mode == .standalone, let standalone = repository.standalone {
                let account = standalone.accountInfo
                switch account.state {
                case .signedIn:
                    // The details (since when, cookies.txt, sign out) are on the account screen.
                    Button { shell.open(.account) } label: {
                        row(title: "Signed in to YouTube", subtitle: AccountText.row(account), icon: "person.crop.circle.fill",
                            fill: AnyShapeStyle(StowGradient.linear), chevron: true)
                    }
                    .buttonStyle(.plain)
                case .signedOut, .expired:
                    VStack(alignment: .leading, spacing: 12) {
                        row(title: account.state == .expired ? "YouTube signed you out" : "Not signed in",
                            subtitle: "Sign in for Home, Subscriptions and members-only videos.",
                            icon: "person.crop.circle", fill: AnyShapeStyle(colors.chip), iconColor: colors.secondaryText)
                        PillButton(label: account.state == .expired ? "Sign in again" : "Sign in to YouTube",
                                   systemImage: "person.badge.key", filled: true) { shell.signingIn = true }
                            .fixedSize()
                    }
                }
            } else {
                row(title: "Paired with your Mac", subtitle: repository.isDemo ? "Sample videos: nothing is sent anywhere" : syncText,
                    icon: "desktopcomputer", fill: AnyShapeStyle(StowGradient.linear))
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 4)
        .animation(Motion.standard, value: repository.standalone?.accountInfo.state)
    }

    private func row(title: String, subtitle: String, icon: String, fill: AnyShapeStyle,
                     iconColor: Color = .white, chevron: Bool = false) -> some View {
        HStack(spacing: 14) {
            Circle()
                .fill(fill)
                .frame(width: 56, height: 56)
                .overlay { Image(systemName: icon).font(.system(size: 26, weight: .medium)).foregroundStyle(iconColor) }
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.title3.weight(.bold))
                    .foregroundStyle(colors.text)
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(colors.secondaryText)
                    .lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if chevron {
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(colors.secondaryText.opacity(0.6))
            }
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }

    /// "Checked 2 minutes ago", or why it couldn't (as in Settings).
    private var syncText: String {
        if let error = repository.syncError { return error }
        guard let last = repository.lastSync else { return "Not checked yet" }
        let ago = Format.ago(last)
        return "Checked " + ago.prefix(1).lowercased() + ago.dropFirst()
    }
}

/// The latest you watched, in a row that scrolls sideways; "View all" opens History.
private struct HistoryShelf: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    static let count = 12

    var body: some View {
        let history = repository.history
        let latest = Array(history.prefix(Self.count))
        let actions = shell.historyActions(history)
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(text: "History") {
                if !history.isEmpty {
                    Button("View all") { shell.open(.history) }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .padding(.horizontal, 8)
                        .frame(minHeight: 36)
                }
            }
            if latest.isEmpty {
                EmptyState("Videos you watch show up here.")
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(latest) { item in
                            HistoryCard(item: item, actions: actions)
                                .transition(.opacity.combined(with: .scale(scale: 0.9)))
                        }
                    }
                    .scrollTargetLayout()
                    .padding(.horizontal, 16)
                }
                .scrollTargetBehavior(.viewAligned)
                // A card taken off the row fades and the rest close the gap; a new one slides in first.
                .animation(Motion.standard, value: latest.map(\.id))
            }
        }
        .animation(Motion.standard, value: latest.isEmpty)
    }
}

/// One video on the History row: a small thumbnail with how far you got, the title and channel.
private struct HistoryCard: View {
    let item: VideoItem
    let actions: VideoActions
    @Environment(\.calm) private var calm
    @Environment(\.stowColors) private var colors

    static let width: CGFloat = 160

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !calm {
                Thumbnail(item: item, cornerRadius: 10)
            }
            HStack(alignment: .top, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.video.title)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    Text(item.video.channelTitle)
                        .font(.caption)
                        .foregroundStyle(colors.secondaryText)
                        .lineLimit(1)
                    if calm { WatchedLine(fraction: item.progress) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Menu {
                    VideoMenuItems(item: item, actions: actions)
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(colors.secondaryText)
                        .frame(width: 28, height: 34)
                        .contentShape(Rectangle())
                }
                .padding(.top, -8)
                .padding(.trailing, -8)
                .accessibilityLabel("More")
            }
        }
        .frame(width: Self.width, alignment: .topLeading)
        .contentShape(Rectangle())
        .onTapGesture { actions.play(item) }
        .contextMenu { VideoMenuItems(item: item, actions: actions) }
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: "Play") { actions.play(item) }
    }
}

/// Downloads, channels, time watched and settings, as Settings' rows.
private struct YouRows: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @State private var storage: Int64?

    var body: some View {
        let downloaded = repository.downloadItems.filter(\.isPlayable).count
        // Read so the time updates as you watch.
        let _ = repository.stats.changes
        let today = repository.stats.today().seconds
        VStack(spacing: 0) {
            row(SettingLabel("Your downloads", downloadsText(downloaded), icon: "arrow.down.circle.fill", color: .blue)) {
                shell.selectRoot(.downloads)
            }
            divider
            row(SettingLabel("Your channels", "\(channelCount) followed", icon: "person.2.fill", color: .orange)) {
                // On its own the phone's channels can be ordered and removed; with the Mac, it lists the Mac's.
                shell.open(repository.mode == .standalone ? .channelsManage : .channels)
            }
            divider
            row(SettingLabel("Time watched", "Today: \(Format.minutes(seconds: today))", icon: "chart.bar.fill", color: .purple)) {
                shell.open(.report)
            }
            divider
            row(SettingLabel("Settings", "Look, playback, downloads and the Mac", icon: "gearshape.fill", color: .gray)) {
                shell.open(.settings)
            }
        }
        .task(id: downloaded) { storage = await repository.storageUsed() }
    }

    private var channelCount: Int {
        repository.mode == .standalone ? repository.standalone?.channels.count ?? 0 : repository.subscribedChannels.count
    }

    private func downloadsText(_ count: Int) -> String {
        [Format.count(count, "video"), count > 0 ? storage.map(Format.bytes) : nil].compactMap { $0 }.joined(separator: " · ")
    }

    private func row(_ label: SettingLabel, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                label
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(colors.secondaryText.opacity(0.6))
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// Starts at the text, as under Settings' rows (16 + icon 30 + gap 14).
    private var divider: some View {
        Rectangle().fill(colors.divider).frame(height: 0.5).padding(.leading, 60)
    }
}
