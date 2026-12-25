import StowKit
import SwiftUI

/// Like YouTube's Subscriptions: new videos from every channel you subscribe to (YouTube's feed)
/// and every channel followed here, newest first. The channel pictures on top filter it; "All"
/// lists the channels.
struct SubscriptionsScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @SceneStorage("subscriptions.channel") private var selected = ""

    var body: some View {
        let channels = repository.subscribedChannels
        let feed = repository.subscriptionsFeed
        let shown = selected.isEmpty ? feed : feed.filter { $0.video.channelId == selected }
        let actions = shell.actions
        ScrollView {
            LazyVStack(spacing: 0) {
                if !channels.isEmpty {
                    HStack(spacing: 0) {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 4) {
                                ForEach(channels) { channel in
                                    ChannelBubble(channel: channel, selected: selected == channel.id, dimmed: !selected.isEmpty && selected != channel.id) {
                                        // That channel's videos show at once, as on YouTube (no sliding
                                        // cards); the bubble's ring fades (ChannelBubble).
                                        withoutAnimation { selected = selected == channel.id ? "" : channel.id }
                                    }
                                }
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 8)
                        }
                        Button(tr("All")) { shell.open(.channelsManage) }
                            .font(.body.weight(.medium))
                            .padding(.horizontal, 14)
                            .accessibilityLabel(tr("All channels"))
                    }
                }
                if !selected.isEmpty {
                    HStack {
                        Text(channels.first { $0.id == selected }?.title ?? repository.channelTitle(selected))
                            .font(.body.weight(.medium))
                            .foregroundStyle(colors.text)
                            .lineLimit(1)
                        Spacer()
                        Button(tr("View channel")) { shell.openChannel(selected) }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
                }
                if shown.isEmpty {
                    EmptyState(tr("No videos yet. Follow channels, or pull down to check them."))
                }
                FeedVideos(items: shown, actions: actions)
                if !shown.isEmpty {
                    Text(tr("That's everything for now. Pull up for new videos."))
                        .font(.footnote)
                        .foregroundStyle(colors.secondaryText)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 28)
                }
            }
            .pullUpToRefresh(tab: .subscriptions) { await shell.refresh() }
        }
        .prefetchesStreams()
        .background(colors.background)
        .refreshable { await shell.refresh() }
        .navigationTitle(tr("Subscriptions"))
        .toolbar { TabToolbar(shell: shell) }
        .onChange(of: channels.map(\.id)) { _, ids in
            if !selected.isEmpty, !ids.contains(selected) { selected = "" }
        }
    }
}

/// A channel on the row above Subscriptions: its picture (ringed when picked) and name.
private struct ChannelBubble: View {
    let channel: KnownChannel
    let selected: Bool
    let dimmed: Bool
    let action: () -> Void
    @Environment(\.stowColors) private var colors

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                ChannelAvatar(url: channel.avatarURL, name: channel.title, size: 52)
                    .padding(3)
                    .overlay { if selected { Circle().strokeBorder(colors.accent, lineWidth: 2) } }
                Text(channel.title)
                    .font(.caption2)
                    .foregroundStyle(dimmed ? colors.secondaryText : colors.text)
                    .lineLimit(1)
            }
            .frame(width: 72)
            .padding(.vertical, 4)
            // The ring and the dimming fade quickly, even though the feed below switches at once
            // (withoutAnimation), like a Chip.
            .transaction(value: selected) { transaction in
                transaction.animation = Motion.quick
                transaction.disablesAnimations = false
            }
            .transaction(value: dimmed) { transaction in
                transaction.animation = Motion.quick
                transaction.disablesAnimations = false
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(channel.title)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
