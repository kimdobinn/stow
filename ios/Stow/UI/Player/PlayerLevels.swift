import StowKit
import SwiftUI
import UIKit

/// The screen's brightness, changed by a finger on the full-screen video (see `PlayerSwipe`), and
/// the badge that shows it. One per full-screen video.
@MainActor @Observable
final class PlayerLevels {
    /// The level (0…1) on screen now; nil once it has faded.
    private(set) var shown: Double?

    @ObservationIgnored private var drag: LevelDrag?
    @ObservationIgnored private var brightness = BorrowedBrightness()
    @ObservationIgnored private var hiding: Task<Void, Never>?

    // MARK: - The finger

    func begin(distance: CGFloat, height: CGFloat) {
        let level = screen.map { Double($0.brightness) } ?? 0.5
        drag = LevelDrag(level: level, distance: distance, height: height)
        show(level)
    }

    func move(distance: CGFloat) {
        guard drag != nil else { return }
        drag?.move(to: distance)
        guard let level = drag?.level, level != shown else { return }
        if let screen { screen.brightness = brightness.choose(level, current: screen.brightness) }
        show(level)
    }

    func end() {
        drag = nil
        hideSoon()
    }

    // MARK: - Coming and going

    /// Full screen is over, or the player: the brightness goes back to what it was.
    func stop() {
        drag = nil
        hiding?.cancel()
        shown = nil
        if let original = brightness.giveBack() { screen?.brightness = original }
    }

    func leaveApp() {
        if let original = brightness.leaveApp() { screen?.brightness = original }
    }

    func returnToApp() {
        guard let screen, let chosen = brightness.returnToApp(current: screen.brightness) else { return }
        screen.brightness = chosen
    }

    // MARK: - The badge

    private func show(_ level: Double) {
        hiding?.cancel()
        if shown == nil { withAnimation(Motion.quick) { shown = level } } else { shown = level }
    }

    private func hideSoon() {
        hiding?.cancel()
        hiding = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(700))
            guard !Task.isCancelled else { return }
            withAnimation(Motion.fade) { self?.shown = nil }
        }
    }

    private var screen: UIScreen? {
        UIApplication.shared.connectedScenes.lazy.compactMap { ($0 as? UIWindowScene)?.screen }.first
    }
}

/// The level under the finger: an icon and a bar, along the top of the full-screen video.
struct LevelBadge: View {
    let levels: PlayerLevels

    var body: some View {
        if let level = levels.shown {
            HStack(spacing: 10) {
                Image(systemName: level < 0.5 ? "sun.min.fill" : "sun.max.fill")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(width: 22)
                Capsule().fill(.white.opacity(0.3))
                    .frame(width: 130, height: 4)
                    .overlay(alignment: .leading) {
                        Capsule().fill(.white).frame(width: 130 * level, height: 4)
                    }
            }
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(.black.opacity(0.55), in: Capsule())
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, 24)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .transition(.opacity)
        }
    }
}
