import StowKit
import SwiftUI

/// Settings › Downloads › "Download new videos automatically": a switch for each followed channel
/// (the Mac's, or the phone's own), the same setting as the round arrow on a channel's page.
struct AutoDownloadsScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors

    var body: some View {
        let channels = repository.channels
        let standalone = repository.mode == .standalone
        List {
            Section {
                if channels.isEmpty {
                    if standalone {
                        NavigationLink(value: Route.channelsManage) {
                            SettingLabel("Your channels", "Follow channels to pick from", icon: "person.2.fill", color: .orange)
                        }
                    }
                } else {
                    ForEach(channels) { channel in
                        // Through the repository: turning one on starts from now, so the channel's
                        // older videos aren't queued.
                        Toggle(isOn: Binding(get: { repository.isAutoDownloading(channel.id) },
                                             set: { repository.setAutoDownload(channel.id, $0) })) {
                            HStack(spacing: 14) {
                                ChannelAvatar(url: channel.avatarURL ?? repository.avatars[channel.id], name: channel.title, size: 44)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(channel.title)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(colors.text)
                                        .lineLimit(1)
                                    if let handle = channel.handle {
                                        Text(handle)
                                            .font(.caption)
                                            .foregroundStyle(colors.secondaryText)
                                            .lineLimit(1)
                                    }
                                }
                            }
                        }
                    }
                }
            } footer: {
                Text(footer(empty: channels.isEmpty, standalone: standalone))
            }
            .toggleStyle(.switch)
            .tint(.green)
            .listRowBackground(colors.raised)
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle("Automatic downloads")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func footer(empty: Bool, standalone: Bool) -> String {
        if empty {
            return standalone ? "You don't follow any channels yet. Follow some in Your channels, then pick here the ones whose new videos download by themselves."
                              : "The Mac doesn't follow any channels yet. Follow channels in Stow on the Mac, then pick here the ones whose new videos download by themselves."
        }
        let prefs = repository.prefs
        return "New videos from the channels turned on here download by themselves"
            + (prefs.wifiOnly ? " when the phone is on Wi-Fi" : "")
            + ", at up to \(prefs.downloadQuality.label). Videos from before you turn a channel on don't download."
    }
}
