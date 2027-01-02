import StowKit
import SwiftUI

/// Settings' tabs: one group of rows shows at a time, instead of one long scroll.
enum SettingsTab: String, CaseIterable, Identifiable {
    case general, account, playback, downloads, about

    var id: String { rawValue }

    var label: String {
        switch self {
        case .general: tr("General")
        case .account: tr("Account")
        case .playback: tr("Playback")
        case .downloads: tr("Downloads")
        case .about: tr("About")
        }
    }
}

/// Settings, as rows in iOS Settings' style under a row of tabs: General (language and look),
/// Account (the YouTube sign-in, channels and groups), Playback, Downloads and About.
struct SettingsScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(UpdateChecker.self) private var updates
    @Environment(\.stowColors) private var colors
    /// The tab showing: General when Settings opens, unless something asked for another (the
    /// account's shortcuts open Account). It stays while Settings is open.
    @State private var tab: SettingsTab
    @State private var storage: Int64?
    @State private var ytDlpVersion: String?
    @State private var confirmDeleteWatched = false
    @State private var confirmDeleteAll = false

    init(tab: SettingsTab = .general) {
        _tab = State(initialValue: tab)
    }

    var body: some View {
        List {
            switch tab {
            case .general: general
            case .account: account
            case .playback: playback
            case .downloads: downloads
            case .about: about
            }
        }
        // The tabs stay put above the rows.
        .safeAreaInset(edge: .top, spacing: 0) {
            SettingsTabBar(tab: $tab)
                .background(colors.groupedBackground)
        }
        .tint(colors.accent)
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(tr("Settings"))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: repository.downloadIds().count) { storage = await repository.storageUsed() }
        .task { ytDlpVersion = (try? await YtDlp.shared.version())?.ytDlp ?? "unknown" }
        .alert(tr("Delete watched downloads?"), isPresented: $confirmDeleteWatched) {
            Button(tr("Cancel"), role: .cancel) {}
            Button(tr("Delete"), role: .destructive) { delete(watchedDownloads) }
        } message: {
            Text(deleteMessage(watchedDownloads))
        }
        .alert(tr("Delete all downloads?"), isPresented: $confirmDeleteAll) {
            Button(tr("Cancel"), role: .cancel) {}
            Button(tr("Delete all"), role: .destructive) {
                let count = repository.downloadIds().count
                shell.closePlayer()
                repository.deleteAllDownloads()
                Task { storage = await repository.storageUsed() }
                shell.notify(count == 1 ? tr("Deleted 1 video") : tr("Deleted %@ videos", count))
            }
        } message: {
            let count = repository.downloadIds().count
            Text(tr("Deletes %@ (%@) from this phone and stops downloads under way. Videos stay in your lists; they aren't downloaded again unless you ask.", Format.count(count, "video"), storage.map(Format.bytes) ?? "…"))
        }
    }

    // MARK: - General

    @ViewBuilder private var general: some View {
        @Bindable var prefs = repository.prefs
        Section {
            // A menu whose choice sits on the right. Its title is in both languages, so it can
            // be found from the wrong one.
            Menu {
                Picker("Language · 언어", selection: $prefs.language) {
                    ForEach(LanguageChoice.allCases) { Text($0.label).tag($0) }
                }
            } label: {
                SettingValueLabel(SettingLabel("Language · 언어", tr("The app's own text; videos stay as they are"),
                                               icon: "globe", color: .blue)) {
                    HStack(spacing: 4) {
                        Text(prefs.language.label)
                        Image(systemName: "chevron.up.chevron.down").font(.caption.weight(.semibold))
                    }
                }
                .multilineTextAlignment(.leading)
                .contentShape(Rectangle())
            }
            .accessibilityValue(prefs.language.label)
            NavigationLink(value: Route.videoTitles) {
                SettingValueLabel(SettingLabel(tr("Video titles"), prefs.titleLanguage.detail, icon: "textformat", color: .indigo)) {
                    Text(prefs.titleLanguage.label)
                }
            }
        }
        .listRowBackground(colors.raised)

        Section(tr("Appearance")) {
            ThemePicker(selected: prefs.theme) { theme in
                // No SwiftUI animation: the whole screen cross-fades once (WindowStyle.crossfade).
                prefs.theme = theme
            }
            .listRowInsets(EdgeInsets(top: 12, leading: 8, bottom: 12, trailing: 8))
            NavigationLink(value: Route.videoSize) {
                SettingValueLabel(SettingLabel(tr("Video size"), tr("In Home, Subscriptions and search"),
                                               icon: "rectangle.grid.2x2.fill", color: .pink)) {
                    Text(prefs.videoSize.label)
                }
            }
            Toggle(isOn: $prefs.calm) {
                SettingLabel(tr("Calm mode"), tr("Titles only, no thumbnails"), icon: "text.alignleft", color: .teal)
            }
            Toggle(isOn: $prefs.grayscale) {
                SettingLabel(tr("Black and white"), tr("The app in grayscale (videos stay in color)"),
                             icon: "circle.lefthalf.filled", color: .gray)
            }
        }
        .toggleStyle(.switch)
        .tint(.green)
        .listRowBackground(colors.raised)
    }

    // MARK: - Account

    @ViewBuilder private var account: some View {
        AccountSection()
            .listRowBackground(colors.raised)
        ChannelsSection()
            .listRowBackground(colors.raised)
        Section {
            NavigationLink(value: Route.groups) {
                SettingLabel(tr("Channel groups"), repository.groups.isEmpty ? tr("Home can show just the channels you pick")
                                                                          : Format.count(repository.groups.count, "group"),
                             icon: "folder.fill", color: .orange)
            }
        }
        .listRowBackground(colors.raised)
    }

    // MARK: - Playback

    @ViewBuilder private var playback: some View {
        @Bindable var prefs = repository.prefs
        Section {
            Toggle(isOn: $prefs.autoplay) {
                SettingLabel(tr("Autoplay next video"), prefs.autoplay ? tr("Plays the next video in the list") : tr("Stops at the end of each video"),
                             icon: "play.fill", color: .blue)
            }
            NavigationLink {
                StreamQualityScreen()
            } label: {
                SettingValueLabel(SettingLabel(tr("Streaming quality"), tr("For videos that aren't downloaded"),
                                               icon: "antenna.radiowaves.left.and.right", color: .indigo)) {
                    Text(prefs.streamQuality.label)
                }
            }
            Toggle(isOn: $prefs.loadAheadOnMobile) {
                SettingLabel(tr("Load ahead on mobile data"),
                             tr("Videos start faster, but this uses more data: about %@ MB for each video on screen.", LoadAhead.megabytes),
                             icon: "bolt.fill", color: .orange)
            }
        } footer: {
            Text(tr("On Wi-Fi, the start of videos on screen always loads ahead."))
        }
        .toggleStyle(.switch)
        .tint(.green)
        .listRowBackground(colors.raised)

        Section {
            NavigationLink(value: Route.report) {
                SettingLabel(tr("Your week"), tr("Time watched per day and channel"), icon: "chart.bar.fill", color: .purple)
            }
        }
        .listRowBackground(colors.raised)
    }

    // MARK: - Downloads

    @ViewBuilder private var downloads: some View {
        @Bindable var prefs = repository.prefs
        Section {
            Toggle(isOn: Binding(get: { prefs.wifiOnly }, set: { repository.setWifiOnly($0) })) {
                SettingLabel(tr("Download on Wi-Fi only"), prefs.wifiOnly ? tr("Waits for Wi-Fi") : tr("Also uses mobile data"),
                             icon: "wifi", color: .blue)
            }
            .tint(.green)
            NavigationLink {
                QualityScreen()
            } label: {
                SettingValueLabel(SettingLabel(tr("Quality"), tr("The highest a download takes"), icon: "film", color: .purple)) {
                    Text(prefs.downloadQuality.label)
                }
            }
            SettingValueLabel(SettingLabel(tr("Storage used"), tr("Downloads on this phone"), icon: "internaldrive.fill", color: .gray)) {
                Text(storage.map(Format.bytes) ?? "…")
            }
            .accessibilityElement(children: .combine)
        } footer: {
            Text(tr("Videos download when you tap the download button."))
        }
        .listRowBackground(colors.raised)

        Section {
            // A menu whose choice sits on the right, like Quality's (a menu Picker puts it
            // on a line of its own under a label this long).
            Menu {
                Picker(tr("Delete watched downloads after"), selection: $prefs.deleteWatchedAfter) {
                    ForEach(WatchedCleanup.allCases, id: \.self) { Text($0.label).tag($0) }
                }
            } label: {
                SettingValueLabel(SettingLabel(tr("Delete watched downloads after"),
                                               prefs.deleteWatchedAfter == .never ? tr("Watched videos stay until you delete them")
                                                                                  : tr("Frees space by itself; videos stay in your lists"),
                                               icon: "clock.arrow.circlepath", color: .orange)) {
                    HStack(spacing: 4) {
                        Text(prefs.deleteWatchedAfter.label)
                        Image(systemName: "chevron.up.chevron.down").font(.caption.weight(.semibold))
                    }
                }
                .multilineTextAlignment(.leading)
                .contentShape(Rectangle())
            }
            .accessibilityValue(prefs.deleteWatchedAfter.label)
            Button { confirmDeleteWatched = true } label: {
                SettingLabel(tr("Delete watched downloads"), tr("Frees space; videos stay in your lists"), icon: "trash.fill", color: .orange)
            }
            .disabled(watchedDownloads.isEmpty)
            Button { confirmDeleteAll = true } label: {
                SettingLabel(tr("Delete all downloads"), tr("Every video on this phone, watched or not"),
                             icon: "trash.fill", color: .red, destructive: true)
            }
            .disabled(repository.downloadIds().isEmpty)
        } footer: {
            if prefs.deleteWatchedAfter != .never {
                Text(tr("Watched downloads go %@ after you last watched them, checked when Stow opens and in the background.", prefs.deleteWatchedAfter.label))
            }
        }
        .listRowBackground(colors.raised)
    }

    // MARK: - About

    @ViewBuilder private var about: some View {
        Section {
            updateRow
        } footer: {
            Text(tr("Stow looks for a new version on GitHub once a day."))
        }
        .listRowBackground(colors.raised)

        Section {
            NavigationLink(value: Route.ytdlp) {
                SettingLabel("yt-dlp", tr("Version %@ · updates with the app", ytDlpVersion ?? "…"),
                             icon: "arrow.down.app.fill", color: .green)
            }
        } header: {
            Text(tr("Downloader"))
        } footer: {
            Text(tr("Stow finds, plays and downloads videos with yt-dlp, on this phone. Tap to check that it works."))
        }
        .listRowBackground(colors.raised)
    }

    /// "Stow 0.1.0 · Up to date", "Update to 0.1.1" (opens the release notes), "Checking…", or
    /// why the check failed. Tapping checks again, or opens the update.
    private var updateRow: some View {
        Button {
            if let update = updates.available, updates.status != .checking {
                shell.update = update
            } else {
                Task { await updates.check() }
            }
        } label: {
            HStack {
                if updates.status == .checking {
                    SettingLabel(tr("Stow %@", updates.currentVersion), tr("Checking…"), icon: "arrow.triangle.2.circlepath", color: .gray)
                    Spacer()
                    ProgressView()
                } else if let update = updates.available {
                    SettingLabel(tr("Update to %@", update.version), tr("You have %@ · see what's new", updates.currentVersion),
                                 icon: "arrow.down.circle.fill", color: colors.accent)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.secondaryText.opacity(0.6))
                } else if case .failed(let message) = updates.status {
                    SettingLabel(tr("Stow %@", updates.currentVersion), tr("%@. Tap to try again", message),
                                 icon: "exclamationmark.triangle.fill", color: .orange)
                } else if let checked = updates.lastChecked {
                    SettingLabel(tr("Stow %@", updates.currentVersion), tr("Up to date · checked %@", Self.lowercasedFirst(Format.ago(checked))),
                                 icon: "checkmark.seal.fill", color: .green)
                } else {
                    SettingLabel(tr("Stow %@", updates.currentVersion), tr("Tap to look for an update"), icon: "arrow.triangle.2.circlepath", color: .gray)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(updates.available == nil ? tr("Looks for a new version") : tr("Shows what's new"))
    }

    private static func lowercasedFirst(_ text: String) -> String {
        text.prefix(1).lowercased() + text.dropFirst()
    }

    private var watchedDownloads: [VideoItem] {
        repository.downloadItems.filter { $0.watched && $0.state == .downloaded }
    }

    private func deleteMessage(_ items: [VideoItem]) -> String {
        let bytes = items.reduce(Int64(0)) { $0 + ($1.local?.sizeBytes ?? 0) }
        let size = bytes > 0 ? " (\(Format.bytes(bytes)))" : ""
        return tr("Deletes %@%@ from this phone. They stay in your lists.", Format.count(items.count, "video"), size)
    }

    private func delete(_ items: [VideoItem]) {
        if items.contains(where: { $0.id == shell.player?.currentId }) { shell.closePlayer() }
        items.forEach { repository.deleteDownload($0.id) }
        Task { storage = await repository.storageUsed() }
        shell.notify(items.count == 1 ? tr("Deleted 1 video") : tr("Deleted %@ videos", items.count))
    }
}

/// Download quality, best first. The iPhone stops at 1080p, and says why.
private struct QualityScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors

    var body: some View {
        let prefs = repository.prefs
        List {
            Section {
                ForEach(DownloadQuality.available, id: \.self) { quality in
                    Button {
                        prefs.downloadQuality = quality
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(quality == .p1080 ? tr("1080p (default)") : quality.label)
                                    .foregroundStyle(colors.text)
                                Text(quality.detail)
                                    .font(.footnote)
                                    .foregroundStyle(colors.secondaryText)
                            }
                            Spacer()
                            if prefs.downloadQuality == quality {
                                Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundStyle(colors.accent)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(prefs.downloadQuality == quality ? .isSelected : [])
                }
            } footer: {
                Text(tr("The highest a download takes. Videos without it download at the next best. Videos already downloaded stay as they are.\n\nOn iPhone, downloads stop at 1080p: the phone saves YouTube's H.264 video as it is, and YouTube has none above 1080p."))
            }
            .listRowBackground(colors.raised)
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(tr("Download quality"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Streaming quality, Auto first. The player's gear changes it for the video playing.
private struct StreamQualityScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors

    var body: some View {
        let prefs = repository.prefs
        List {
            Section {
                ForEach(StreamQuality.allCases) { quality in
                    Button {
                        prefs.streamQuality = quality
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(quality == .auto ? tr("Auto (default)") : quality.label)
                                    .foregroundStyle(colors.text)
                                Text(Self.detail(quality))
                                    .font(.footnote)
                                    .foregroundStyle(colors.secondaryText)
                            }
                            Spacer()
                            if prefs.streamQuality == quality {
                                Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundStyle(colors.accent)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(prefs.streamQuality == quality ? .isSelected : [])
                }
            } footer: {
                Text(tr("The most a video plays at when it isn't downloaded. Videos without it play at the next best. To change it for the video playing, tap the gear on the video."))
            }
            .listRowBackground(colors.raised)
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(tr("Streaming quality"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private static func detail(_ quality: StreamQuality) -> String {
        switch quality {
        case .auto: tr("Starts quickly and gets sharper as your connection allows, up to 1080p")
        case .p1080: tr("Full HD; uses the most data")
        case .p720: tr("Sharp on a phone; about half the data of 1080p")
        case .p480: tr("Uses less data")
        case .p360: tr("Uses the least data; fine for talks and podcasts")
        }
    }
}

/// A setting: a white symbol on a colored rounded square, the title and a line under it (also
/// the You tab's rows).
struct SettingLabel: View {
    let title: String
    let subtitle: String
    let icon: String
    let color: Color
    var destructive = false
    @Environment(\.stowColors) private var colors
    @Environment(\.isEnabled) private var isEnabled

    init(_ title: String, _ subtitle: String, icon: String, color: Color, destructive: Bool = false) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.color = color
        self.destructive = destructive
    }

    var body: some View {
        HStack(spacing: 14) {
            RoundedRectangle(cornerRadius: 7, style: .continuous)
                .fill(color)
                .frame(width: 30, height: 30)
                .overlay {
                    Image(systemName: icon)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(.white)
                }
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .foregroundStyle(destructive ? colors.destructive : colors.text)
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(colors.secondaryText)
            }
        }
        .opacity(isEnabled ? 1 : 0.5)
        .padding(.vertical, 2)
    }
}

/// A setting with its value on the right ("Auto", "8 MB", "Never"), kept there at every text
/// size: LabeledContent and a menu Picker put the value on a line of its own under a two-line
/// label like this once the text is bigger, flush left under the icon.
struct SettingValueLabel<Value: View>: View {
    let label: SettingLabel
    let value: Value
    @Environment(\.stowColors) private var colors

    init(_ label: SettingLabel, @ViewBuilder value: () -> Value) {
        self.label = label
        self.value = value()
    }

    var body: some View {
        HStack(spacing: 8) {
            label
            Spacer(minLength: 0)
            value
                .foregroundStyle(colors.secondaryText)
                .fixedSize()
        }
        // The line under it starts at the text, as under the other rows (icon 30 + gap 14).
        .alignmentGuide(.listRowSeparatorLeading) { _ in 44 }
    }
}

/// The four themes as little phone screens in their colors; tap one to switch.
private struct ThemePicker: View {
    let selected: AppTheme
    let onSelect: (AppTheme) -> Void
    @Environment(\.stowColors) private var colors

    var body: some View {
        HStack(spacing: 0) {
            ForEach(AppTheme.allCases, id: \.self) { theme in
                let isSelected = theme == selected
                Button { onSelect(theme) } label: {
                    VStack(spacing: 8) {
                        Group {
                            if theme == .system {
                                HStack(spacing: 0) {
                                    MiniScreen(colors: .light)
                                    MiniScreen(colors: .dark)
                                }
                            } else {
                                MiniScreen(colors: StowColors.of(theme, systemDark: false))
                            }
                        }
                        .frame(width: isSelected ? 54 : 60, height: isSelected ? 84 : 90)
                        .clipShape(RoundedRectangle(cornerRadius: isSelected ? 8 : 11, style: .continuous))
                        .frame(width: 62, height: 92)
                        .overlay {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(isSelected ? colors.accent : colors.divider, lineWidth: isSelected ? 2.5 : 1)
                        }
                        Text(theme.label)
                            .font(.footnote.weight(isSelected ? .semibold : .regular))
                            .foregroundStyle(isSelected ? colors.accent : colors.text)
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                    }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(theme.label)
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
    }
}

/// A tiny screen in a theme's colors: a title, a thumbnail, a line of text and an accent dot.
private struct MiniScreen: View {
    let colors: StowColors

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            RoundedRectangle(cornerRadius: 3).fill(colors.text).frame(maxWidth: 28).frame(height: 5)
            RoundedRectangle(cornerRadius: 4).fill(colors.chip).frame(maxWidth: 44).frame(height: 24).padding(.top, 7)
            RoundedRectangle(cornerRadius: 2).fill(colors.secondaryText).frame(maxWidth: 36).frame(height: 4).padding(.top, 5)
            Spacer(minLength: 0)
            Capsule().fill(colors.raised).frame(maxWidth: 44).frame(height: 10)
                .overlay(alignment: .leading) { Circle().fill(colors.accent).frame(width: 6, height: 6).padding(.leading, 6) }
        }
        .padding(7)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(colors.background)
    }
}

/// Settings' tabs, as chips in a row that stays above the list. The row scrolls sideways where
/// it doesn't fit, and brings the picked tab into view.
private struct SettingsTabBar: View {
    @Binding var tab: SettingsTab

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(SettingsTab.allCases) { option in
                        // The rows change at once, as a feed does under its chips.
                        Chip(label: option.label, selected: tab == option) { withoutAnimation { tab = option } }
                            .id(option)
                            .accessibilityAddTraits(tab == option ? .isSelected : [])
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }
            .onChange(of: tab, initial: true) { _, picked in
                withAnimation(Motion.quick) { proxy.scrollTo(picked, anchor: .center) }
            }
        }
    }
}
