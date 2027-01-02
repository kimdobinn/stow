import StowKit
import SwiftUI

/// The app, with its theme.
struct RootView: View {
    @Environment(Repository.self) private var repository

    var body: some View {
        MainView()
        .stowTheme(repository.prefs, avatars: repository.avatars)
        .onChange(of: repository.prefs.theme, initial: true) { old, theme in
            // A change of theme cross-fades the whole screen at once (UIKit's bars included).
            WindowStyle.apply(theme, crossfade: old != theme)
        }
        .onChange(of: repository.prefs.calm) { WindowStyle.crossfade() }
        .onChange(of: repository.prefs.grayscale) { WindowStyle.crossfade() }
        // Settings › Language: every text follows at once (each view that called `tr` is drawn again).
        .onChange(of: repository.prefs.language) { _, language in AppLanguage.shared.apply(language) }
        // Dates and numbers SwiftUI formats itself.
        .environment(\.locale, AppLanguage.shared.locale)
    }
}

/// The tabs, each with its own navigation stack, and what any screen can bring up.
struct MainView: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell

    var body: some View {
        @Bindable var shell = shell
        TabView(selection: Binding(get: { shell.tab }, set: { shell.select($0) })) {
            NavigationStack(path: $shell.homePath) {
                HomeScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label(tr("Home"), systemImage: "house") }
            .tag(AppTab.home)

            NavigationStack(path: $shell.subscriptionsPath) {
                SubscriptionsScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label(tr("Subscriptions"), systemImage: "play.square.stack") }
            .tag(AppTab.subscriptions)

            NavigationStack(path: $shell.downloadsPath) {
                DownloadsScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label(tr("Downloads"), systemImage: "arrow.down.circle") }
            .tag(AppTab.downloads)

            NavigationStack(path: $shell.youPath) {
                YouScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label(tr("You"), systemImage: "person.crop.circle") }
            .tag(AppTab.you)
        }
        .sheet(item: $shell.grouping) { channel in
            GroupPickerSheet(channel: channel).sheetTheme(repository)
        }
        .sheet(item: $shell.saving) { item in
            SaveToPlaylistSheet(item: item).sheetTheme(repository)
        }
        .sheet(item: $shell.update) { update in
            UpdateSheet(update: update).sheetTheme(repository)
        }
        .sheet(isPresented: $shell.addingChannel) {
            AddChannelSheet().sheetTheme(repository)
        }
        .fullScreenCover(isPresented: $shell.signingIn) {
            SignInScreen().sheetTheme(repository)
        }
        .modifier(CookiesImporter())
        // The watch page and mini player (UI/Player), over the tabs so the sheets above still show.
        .playerHost()
        .nameAlert(tr("New group"), isPresented: $shell.namingNewGroup, confirm: tr("Create")) { name in
            let group = shell.groupActions.create(name)
            shell.open(.group(group.id))
        }
        .modifier(DownloadSizeAlert())
    }
}

/// Where each route goes. Screens other agents build are in their own folders.
struct RouteView: View {
    let route: Route

    var body: some View {
        switch route {
        case .channel(let id): ChannelScreen(channelId: id)
        case .history: HistoryScreen()
        case .groups: GroupsScreen()
        case .group(let id): GroupScreen(groupId: id)
        case .playlist(let id): PlaylistScreen(playlistId: id)
        case .search: SearchScreen()
        case .settings: SettingsScreen()
        case .videoSize: VideoSizeScreen()
        case .videoTitles: VideoTitlesScreen()
        case .report: ReportScreen()
        case .ytdlp: YtDlpDebugView()
        case .account: SettingsScreen(tab: .account)
        case .settingsTab(let tab): SettingsScreen(tab: tab)
        case .channelsManage: ManageChannelsScreen()
        case .importChannels: ImportChannelsScreen()
        }
    }
}

extension View {
    /// The app's routes on this navigation stack.
    func stowRoutes() -> some View {
        coveredByPlayer()
            .miniPlayerRoom()
            .navigationDestination(for: Route.self) { RouteView(route: $0).coveredByPlayer().miniPlayerRoom() }
    }

    /// Out of VoiceOver's reach while the watch page covers it. Set on each screen: the modifier
    /// doesn't reach through the tab and navigation controllers from outside.
    func coveredByPlayer() -> some View {
        modifier(CoveredByPlayer())
    }

    /// The theme in a sheet or cover, which doesn't inherit the app's modifiers.
    func sheetTheme(_ repository: Repository) -> some View {
        stowTheme(repository.prefs, avatars: repository.avatars)
    }

    /// Shows the shell's short messages at the bottom, above the tab bar.
    func toastHost() -> some View {
        modifier(ToastHost())
    }
}

private struct CoveredByPlayer: ViewModifier {
    @Environment(Shell.self) private var shell

    func body(content: Content) -> some View {
        content.accessibilityHidden(shell.playback != nil && shell.playerExpanded)
    }
}

private struct ToastHost: ViewModifier {
    @Environment(Shell.self) private var shell

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let toast = shell.toast {
                // Like YouTube's snackbar: up from the bottom, then a fade without moving; a new
                // message fades the old one out as it comes in.
                ToastView(message: toast.message)
                    // Above the mini player, which is over the screens too.
                    .padding(.bottom, shell.showsMiniPlayer ? MiniPlayer.height : 0)
                    .id(toast.id)
                    .motionTransition(.asymmetric(insertion: .move(edge: .bottom).combined(with: .opacity), removal: .opacity))
                    .allowsHitTesting(false)
            }
        }
    }
}

/// The toolbar of a tab's first screen: search and settings, as on Android.
struct TabToolbar: ToolbarContent {
    let shell: Shell
    /// What Search does instead of searching YouTube (Downloads searches itself).
    var search: (() -> Void)? = nil
    @Environment(\.stowColors) private var colors

    var body: some ToolbarContent {
        ToolbarItemGroup(placement: .topBarTrailing) {
            Button(tr("Search"), systemImage: "magnifyingglass") { if let search { search() } else { shell.open(.search) } }
                .tint(colors.text)
            Button(tr("Settings"), systemImage: "gearshape") { shell.open(.settings) }
                .tint(colors.text)
        }
    }
}

/// Long streams can be several gigabytes: the size first, then download or not.
private struct DownloadSizeAlert: ViewModifier {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell

    func body(content: Content) -> some View {
        @Bindable var shell = shell
        content.sheet(item: $shell.sizing) { item in
            DownloadSizeSheet(item: item).sheetTheme(repository)
        }
    }
}

private struct DownloadSizeSheet: View {
    let item: VideoItem
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @Environment(\.dismiss) private var dismiss
    @State private var size: Int64?
    @State private var checking = true

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr("Download %@ video?", Format.duration(ms: item.durationMs)))
                .font(.title3.weight(.semibold))
                .foregroundStyle(colors.text)
            Text(item.video.title)
                .font(.body.weight(.medium))
                .foregroundStyle(colors.text)
                .lineLimit(2)
            HStack(spacing: 8) {
                if checking {
                    ProgressView().controlSize(.small)
                    Text(tr("Checking the size…"))
                } else {
                    Text(sizeText)
                }
            }
            .animation(Motion.quick, value: checking)
            .font(.subheadline)
            .foregroundStyle(colors.secondaryText)
            HStack(spacing: 12) {
                Button {
                    dismiss()
                } label: {
                    Text(tr("Cancel")).frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                Button {
                    dismiss()
                    repository.download(item)
                    shell.notify(tr("Downloading"))
                } label: {
                    Text(tr("Download")).fontWeight(.semibold).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
            }
            .controlSize(.large)
            .buttonBorderShape(.capsule)
            .padding(.top, 16)
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .leading)
        .presentationDetents([.height(230)])
        .presentationBackground(colors.raised)
        .task {
            size = await repository.downloadSize(item)
            checking = false
        }
    }

    /// yt-dlp's figure; the repository falls back to an estimate from the length.
    private var sizeText: String {
        let quality = tr("up to %@", repository.prefs.downloadQuality.label)
        guard let size else { return tr("Size unknown (%@)", quality) }
        return tr("Size: %@ (%@)", Format.bytes(size), quality)
    }
}
