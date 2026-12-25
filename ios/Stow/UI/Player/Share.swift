import StowKit
import SwiftUI
import UIKit

/// Shares a video's YouTube link through the system share sheet, from a pill or a menu item.
@MainActor
enum Share {
    /// Opens the share sheet over whatever is on screen. From a menu it waits for the menu to
    /// finish closing first (UIKit won't present over a closing menu).
    static func present(_ url: URL) {
        Task {
            for _ in 0..<20 {
                if let top = topController(), !top.isBeingPresented, !top.isBeingDismissed {
                    let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
                    sheet.popoverPresentationController?.sourceView = top.view
                    top.present(sheet, animated: true)
                    return
                }
                try? await Task.sleep(for: .milliseconds(50))
            }
        }
    }

    /// The video's link; from where it is when `from` is the player playing it.
    static func video(_ video: Video, from player: PlaybackController? = nil) {
        let at = player.flatMap { $0.currentId == video.id ? $0.position : nil }
        present(video.shareURL(at: at))
    }

    private static func topController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
        var top = scene?.keyWindow?.rootViewController
        while let presented = top?.presentedViewController, !presented.isBeingDismissed { top = presented }
        return top
    }
}

/// The watch page's Share pill: the link at once, or, once the video is under way, a choice of
/// the link or the link from the current time.
struct SharePill: View {
    let item: VideoItem
    let controller: PlaybackController

    var body: some View {
        // Only whether there's a time to share from: the pill below redraws when that flips, not
        // with every tick of the clock (which would close its menu).
        SharePillContent(item: item, controller: controller, underWay: controller.position >= 1)
    }
}

private struct SharePillContent: View {
    let item: VideoItem
    let controller: PlaybackController
    let underWay: Bool
    @Environment(\.stowColors) private var colors

    var body: some View {
        if underWay {
            Menu {
                Button(tr("Share link"), systemImage: "link") { Share.video(item.video) }
                Button(tr("Share from current time"), systemImage: "clock") { Share.video(item.video, from: controller) }
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "square.and.arrow.up")
                    Text(tr("Share"))
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(colors.text)
                .padding(.horizontal, 16)
                .frame(minHeight: 40)
                .background(colors.chip, in: Capsule())
                .contentShape(Capsule())
            }
        } else {
            PillButton(label: tr("Share"), systemImage: "square.and.arrow.up") { Share.video(item.video) }
        }
    }
}
