import StowKit
import SwiftUI
import UIKit

extension View {
    /// The player over the app: the watch page when open, the mini player above the tabs when not,
    /// playing whatever `Shell.playback` asks for.
    func playerHost() -> some View {
        modifier(PlayerHost())
    }

    /// The mini player at the bottom of a tab, above the tab bar. Each screen in the tab makes
    /// room for it with `miniPlayerRoom()`.
    func miniPlayerInset() -> some View {
        modifier(MiniPlayerInset())
    }

    /// Room at the end of a screen for the mini player, so its last rows scroll up above it. Set
    /// on each screen: a safe area inset around the tab's navigation stack doesn't reach the
    /// lists and scroll views of the screens inside it.
    func miniPlayerRoom() -> some View {
        modifier(MiniPlayerRoom())
    }
}

private struct PlayerHost: ViewModifier {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(PlaybackController.self) private var controller

    func body(content: Content) -> some View {
        let expanded = shell.playback != nil && shell.playerExpanded
        content
            .overlay {
                if expanded {
                    WatchPage()
                        .accessibilityAddTraits(.isModal)
                        .motionTransition(.move(edge: .bottom))
                }
            }
            // Opening and closing the player from anywhere moves on the player's spring; a drag
            // that ends it brings its own, carrying the finger's speed.
            .defaultAnimation(Motion.player, value: shell.playerExpanded)
            .defaultAnimation(Motion.player, value: shell.playback == nil)
            .environment(\.downloadHold, repository.downloads.hold)
            // The watch page covers the tabs: VoiceOver mustn't reach the hidden cards and tab bar.
            // SwiftUI's accessibilityHidden doesn't reach into the UIKit tab bar controller, so
            // hide its view directly.
            .onChange(of: expanded, initial: true) { _, expanded in CoveredTabs.setHidden(expanded) }
            .onChange(of: shell.playback) { _, request in
                if let request { controller.play(request) } else { controller.stop() }
            }
            .task {
                // `-play <video id>` opens the player on that video at launch (for checking a build).
                let arguments = ProcessInfo.processInfo.arguments
                guard let index = arguments.firstIndex(of: "-play"), index + 1 < arguments.count,
                      let item = repository.item(arguments[index + 1]) else { return }
                shell.play(item)
            }
    }
}

/// The tab bar and navigation bars under the watch page, which are UIKit's: hidden from VoiceOver
/// while the page is up (the screens themselves hide, see `coveredByPlayer`).
@MainActor
private enum CoveredTabs {
    static func setHidden(_ hidden: Bool) {
        // After SwiftUI has put the watch page on screen (or taken it away).
        DispatchQueue.main.async {
            for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
                for window in scene.windows {
                    guard let tabs = tabBarController(in: window.rootViewController) else { continue }
                    tabs.tabBar.accessibilityElementsHidden = hidden
                    for navigation in navigationControllers(under: tabs) {
                        navigation.navigationBar.accessibilityElementsHidden = hidden
                    }
                    UIAccessibility.post(notification: .screenChanged, argument: nil)
                    if !hidden { restoreAfterFullScreen(in: tabs) }
                }
            }
        }
    }

    /// Full screen turns the window sideways and the screens under the watch page are laid out
    /// for it; UIKit doesn't put all of it back upright. A screen can keep the sideways offset it
    /// had landscape (the whole screen shifted aside until it's next scrolled): it goes back to
    /// its left edge. And the large titles collapse: a screen still scrolled to its top gets its
    /// large title back.
    private static func restoreAfterFullScreen(in tabs: UITabBarController) {
        for navigation in navigationControllers(under: tabs) {
            guard let root = navigation.topViewController?.view, let scrollView = firstScrollView(in: root) else { continue }
            let inset = scrollView.adjustedContentInset
            // Only for a screen that scrolls up and down: nothing of it is off to the side.
            if scrollView.contentSize.width <= scrollView.bounds.width - inset.left - inset.right + 1,
               scrollView.contentOffset.x != -inset.left {
                scrollView.contentOffset.x = -inset.left
            }
            guard navigation.navigationBar.prefersLargeTitles || navigation.topViewController?.navigationItem.largeTitleDisplayMode == .always,
                  scrollView.contentOffset.y <= -inset.top + 1 else { continue }
            navigation.navigationBar.sizeToFit()
            navigation.view.layoutIfNeeded()
            scrollView.setContentOffset(CGPoint(x: -scrollView.adjustedContentInset.left, y: -scrollView.adjustedContentInset.top), animated: false)
        }
    }

    private static func navigationControllers(under controller: UIViewController) -> [UINavigationController] {
        controller.children.flatMap { child -> [UINavigationController] in
            (child as? UINavigationController).map { [$0] } ?? navigationControllers(under: child)
        }
    }

    private static func firstScrollView(in view: UIView) -> UIScrollView? {
        var queue = [view]
        while !queue.isEmpty {
            let next = queue.removeFirst()
            if let scrollView = next as? UIScrollView, scrollView.bounds.height > 200 { return scrollView }
            queue += next.subviews
        }
        return nil
    }

    private static func tabBarController(in controller: UIViewController?) -> UITabBarController? {
        guard let controller else { return nil }
        if let tabs = controller as? UITabBarController { return tabs }
        for child in controller.children {
            if let tabs = tabBarController(in: child) { return tabs }
        }
        return nil
    }
}

private struct MiniPlayerInset: ViewModifier {
    @Environment(Shell.self) private var shell

    func body(content: Content) -> some View {
        // Over the screens rather than in their safe area (see `miniPlayerRoom`), so it stays put
        // while screens are pushed and popped under it.
        content
            .overlay(alignment: .bottom) {
                if shell.showsMiniPlayer {
                    MiniPlayer()
                }
            }
    }
}

private struct MiniPlayerRoom: ViewModifier {
    @Environment(Shell.self) private var shell

    func body(content: Content) -> some View {
        content
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if shell.showsMiniPlayer {
                    Color.clear.frame(height: MiniPlayer.height).allowsHitTesting(false)
                }
            }
    }
}

/// The player shrunk above the tabs: the video, its title and channel, play or pause, close, and
/// a thin line for how far it is. Tap or drag it up for the watch page; swipe it aside to close.
struct MiniPlayer: View {
    /// How much of the bottom of a tab it takes: its bar and the gap under it.
    static let height: CGFloat = barHeight + bottomGap
    private static let barHeight: CGFloat = 66
    private static let bottomGap: CGFloat = 6

    @Environment(Shell.self) private var shell
    @Environment(PlaybackController.self) private var controller
    @Environment(\.stowColors) private var colors
    /// Sideways, following the finger to swipe it away.
    @State private var swipe: CGFloat = 0
    /// Up, following the finger (held back a little) toward the watch page.
    @State private var lift: CGFloat = 0

    var body: some View {
        let item = controller.current
        HStack(spacing: 0) {
            VideoSurface(controller: controller, fill: true)
                .frame(width: 96, height: 54)
                .overlay {
                    // A stream's thumbnail until its picture comes, and all along while listening only.
                    if controller.isStreaming, !controller.hasFirstFrame, let item {
                        RemoteImage(item.video.thumbnailURL).id(item.id).transition(.opacity)
                    }
                }
                .overlay {
                    if controller.isResolving { ProgressView().controlSize(.small).tint(.white) }
                }
                .animation(Motion.fade, value: controller.hasFirstFrame)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                .padding(.leading, 6)
            VStack(alignment: .leading, spacing: 2) {
                Text(item?.video.title ?? "")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(colors.text)
                    .lineLimit(1)
                Text(controller.error ?? item?.video.channelTitle ?? "")
                    .font(.caption)
                    .foregroundStyle(colors.secondaryText)
                    .lineLimit(1)
            }
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                controller.togglePlay()
            } label: {
                Image(systemName: controller.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(colors.text)
                    // Play and pause morph into each other.
                    .contentTransition(.symbolEffect(.replace))
                    .animation(Motion.quick, value: controller.isPlaying)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(controller.isPlaying ? tr("Pause") : tr("Play"))
            Button {
                shell.closePlayer()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(colors.text)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.trailing, 4)
            .accessibilityLabel(tr("Close"))
        }
        .frame(height: Self.barHeight)
        .background(colors.raised)
        .overlay(alignment: .bottomLeading) {
            GeometryReader { proxy in
                Rectangle().fill(colors.accent)
                    .frame(width: proxy.size.width * controller.fraction, height: 2)
                    .frame(maxHeight: .infinity, alignment: .bottom)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .shadow(color: .black.opacity(0.12), radius: 10, y: 2)
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(colors.divider.opacity(0.6), lineWidth: 0.5)
        }
        .padding(.horizontal, 8)
        .padding(.bottom, Self.bottomGap)
        .offset(x: swipe, y: lift)
        .opacity(1 - min(abs(swipe) / 300, 0.8))
        .contentShape(Rectangle())
        .onTapGesture { expand() }
        .gesture(
            DragGesture(minimumDistance: 12)
                .onChanged { value in
                    if abs(value.translation.width) > abs(value.translation.height) {
                        swipe = value.translation.width
                    } else {
                        lift = MotionRules.miniPlayerLift(value.translation.height)
                    }
                }
                .onEnded(released)
        )
        // Swiped away it has already gone sideways: it only fades. Otherwise it comes up from,
        // and goes down to, the bottom.
        .motionTransition(swipe != 0 ? .opacity : .move(edge: .bottom).combined(with: .opacity))
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: tr("Open player")) { expand() }
    }

    private func released(_ value: DragGesture.Value) {
        switch MotionRules.miniPlayerRelease(translation: value.translation, predictedEnd: value.predictedEndTranslation,
                                             velocity: value.velocity) {
        case .dismiss(let direction):
            // Carries on at the fling's speed off the side, and only then stops the video.
            let target = direction * MotionRules.miniPlayerFling
            withAnimation(Motion.settle(from: swipe, to: target, velocity: value.velocity.width, duration: 0.22)) {
                swipe = target
            } completion: {
                shell.closePlayer()
            }
        case .expand:
            expand()
        case .settle:
            let sideways = swipe != 0
            withAnimation(Motion.settle(from: sideways ? swipe : lift, to: 0,
                                        velocity: sideways ? value.velocity.width : value.velocity.height * 0.6, duration: 0.28)) {
                swipe = 0
                lift = 0
            }
        }
    }

    private func expand() {
        withAnimation(Motion.player) { shell.playerExpanded = true }
    }
}

nonisolated private struct DownloadHoldKey: EnvironmentKey {
    static let defaultValue = DownloadManager.Hold.none
}

extension EnvironmentValues {
    /// Why waiting downloads aren't running (no connection, waiting for Wi-Fi), for their status.
    nonisolated var downloadHold: DownloadManager.Hold {
        get { self[DownloadHoldKey.self] }
        set { self[DownloadHoldKey.self] = newValue }
    }
}
