import StowKit
import SwiftUI

/// First launch: the Welcome screen (with the Mac, or on its own). With the Mac: the pair screen
/// until paired, then the app; when the Mac unpairs this phone, the repository says so and the pair
/// screen comes back with the reason. On its own (or in demo mode): the app.
struct RootView: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell

    enum Screen: Hashable { case welcome, pair, app }

    static func screen(mode: AppMode, paired: Bool) -> Screen {
        switch mode {
        case .choosing: .welcome
        case .mac: paired ? .app : .pair
        case .standalone: .app
        }
    }

    var body: some View {
        let screen = Self.screen(mode: repository.mode, paired: repository.pairState == .paired)
        Group {
            switch screen {
            case .welcome: ModeChooser().transition(.opacity)
            case .pair: PairScreen().transition(.opacity)
            case .app: MainView().transition(.opacity)
            }
        }
        .animation(Motion.screen, value: screen)
        // Another mode, or unpaired: the app comes back on Home, not on screens of the old one.
        .onChange(of: repository.mode) { shell.resetNavigation() }
        .onChange(of: screen) { _, screen in if screen != .app { shell.resetNavigation() } }
        .stowTheme(repository.prefs, avatars: repository.avatars)
        .onChange(of: repository.prefs.theme, initial: true) { old, theme in
            // A change of theme cross-fades the whole screen at once (UIKit's bars included).
            WindowStyle.apply(theme, crossfade: old != theme)
        }
        .onChange(of: repository.prefs.calm) { WindowStyle.crossfade() }
        .onChange(of: repository.prefs.grayscale) { WindowStyle.crossfade() }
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
            .tabItem { Label("Home", systemImage: "house") }
            .tag(AppTab.home)

            NavigationStack(path: $shell.subscriptionsPath) {
                SubscriptionsScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label("Subscriptions", systemImage: "play.square.stack") }
            .tag(AppTab.subscriptions)

            NavigationStack(path: $shell.downloadsPath) {
                DownloadsScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label("Downloads", systemImage: "arrow.down.circle") }
            .tag(AppTab.downloads)

            NavigationStack(path: $shell.youPath) {
                YouScreen().stowRoutes()
            }
            .miniPlayerInset()
            .toastHost()
            .tabItem { Label("You", systemImage: "person.crop.circle") }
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
        .alert("Pair with this Mac?", isPresented: Binding(get: { shell.pairingLink != nil }, set: { if !$0 { shell.pairingLink = nil } })) {
            Button("Cancel", role: .cancel) { shell.pairingLink = nil }
            Button("Pair") {
                guard let link = shell.pairingLink else { return }
                shell.pairingLink = nil
                shell.closePlayer()
                Task { await repository.pair(link) }
            }
        } message: {
            Text("Stow stops working on its own; your channels on this phone are kept for later.")
        }
        // The watch page and mini player (UI/Player), over the tabs so the sheets above still show.
        .playerHost()
        .nameAlert("New group", isPresented: $shell.namingNewGroup, confirm: "Create") { name in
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
        case .channels: ChannelsScreen()
        case .history: HistoryScreen()
        case .groups: GroupsScreen()
        case .group(let id): GroupScreen(groupId: id)
        case .playlist(let id): PlaylistScreen(playlistId: id)
        case .search: SearchScreen()
        case .settings: SettingsScreen()
        case .report: ReportScreen()
        case .ytdlp: YtDlpDebugView()
        case .account: AccountScreen()
        case .channelsManage: ManageChannelsScreen()
        case .importChannels: ImportChannelsScreen()
        case .autoDownloads: AutoDownloadsScreen()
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
            Button("Search", systemImage: "magnifyingglass") { if let search { search() } else { shell.open(.search) } }
                .tint(colors.text)
            Button("Settings", systemImage: "gearshape") { shell.open(.settings) }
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
            Text("Download \(Format.duration(ms: item.durationMs)) video?")
                .font(.title3.weight(.semibold))
                .foregroundStyle(colors.text)
            Text(item.video.title)
                .font(.body.weight(.medium))
                .foregroundStyle(colors.text)
                .lineLimit(2)
            HStack(spacing: 8) {
                if checking {
                    ProgressView().controlSize(.small)
                    Text("Checking the size…")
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
                    Text("Cancel").frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                Button {
                    dismiss()
                    repository.download(item)
                    shell.notify("Downloading")
                } label: {
                    Text("Download").fontWeight(.semibold).frame(maxWidth: .infinity)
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
        let quality = "up to \(repository.prefs.downloadQuality.label)"
        guard let size else { return "Size unknown (\(quality))" }
        return "Size: \(Format.bytes(size)) (\(quality))"
    }
}
