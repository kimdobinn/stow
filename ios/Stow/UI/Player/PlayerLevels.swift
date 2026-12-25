import AVFoundation
import MediaPlayer
import os
import StowKit
import SwiftUI
import UIKit

/// The screen's brightness and the phone's volume, changed by a finger on the full-screen video
/// (see `PlayerSwipe`), and the badge that shows them. One per full-screen video.
@MainActor @Observable
final class PlayerLevels {
    struct Shown: Equatable {
        var kind: PlayerSwipe
        var level: Double
    }

    /// On screen now; nil once it has faded.
    private(set) var shown: Shown?

    @ObservationIgnored private var drag: LevelDrag?
    @ObservationIgnored private var brightness = BorrowedBrightness()
    @ObservationIgnored private var hiding: Task<Void, Never>?
    @ObservationIgnored private var volumeWatch: NSKeyValueObservation?
    /// iOS lets an app change the phone's volume only through this view's slider. While it's on
    /// screen (out of sight) iOS doesn't show its own volume indicator either.
    @ObservationIgnored private(set) lazy var volumeView = MPVolumeView(frame: CGRect(x: -4000, y: -4000, width: 200, height: 40))
    @ObservationIgnored private let log = Logger(subsystem: "dev.stow.ios", category: "player")

    // MARK: - The finger

    func begin(_ kind: PlayerSwipe, distance: CGFloat, height: CGFloat) {
        let level = kind == .volume ? Double(AVAudioSession.sharedInstance().outputVolume) : screen.map { Double($0.brightness) } ?? 0.5
        drag = LevelDrag(level: level, distance: distance, height: height)
        show(kind, level)
    }

    func move(_ kind: PlayerSwipe, distance: CGFloat) {
        guard drag != nil else { return }
        drag?.move(to: distance)
        guard let level = drag?.level, level != shown?.level else { return }
        set(kind, level)
        show(kind, level)
    }

    func end() {
        drag = nil
        hideSoon()
    }

    private func set(_ kind: PlayerSwipe, _ level: Double) {
        switch kind {
        case .brightness:
            guard let screen else { return }
            screen.brightness = brightness.choose(level, current: screen.brightness)
        case .volume:
            guard let slider = volumeView.subviews.lazy.compactMap({ $0 as? UISlider }).first else {
                log.warning("No volume slider to move")
                return
            }
            slider.value = Float(level)
        case .leave: break
        }
    }

    // MARK: - Coming and going

    /// Full screen is on. With iOS's own indicator out of the way, the volume buttons show the badge.
    func start() {
        guard volumeWatch == nil else { return }
        volumeWatch = AVAudioSession.sharedInstance().observe(\.outputVolume, options: [.new]) { @Sendable [weak self] _, change in
            guard let volume = change.newValue else { return }
            Task { @MainActor in self?.volumeChanged(Double(volume)) }
        }
    }

    /// Full screen is over, or the player: the brightness goes back to what it was.
    func stop() {
        volumeWatch?.invalidate()
        volumeWatch = nil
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

    private func volumeChanged(_ level: Double) {
        guard drag == nil else { return }
        show(.volume, level)
        hideSoon()
    }

    // MARK: - The badge

    private func show(_ kind: PlayerSwipe, _ level: Double) {
        hiding?.cancel()
        let new = Shown(kind: kind, level: level)
        if shown == nil { withAnimation(Motion.quick) { shown = new } } else { shown = new }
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
        if let shown = levels.shown {
            HStack(spacing: 10) {
                Image(systemName: icon(shown))
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(width: 22)
                Capsule().fill(.white.opacity(0.3))
                    .frame(width: 130, height: 4)
                    .overlay(alignment: .leading) {
                        Capsule().fill(.white).frame(width: 130 * shown.level, height: 4)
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

    private func icon(_ shown: PlayerLevels.Shown) -> String {
        guard shown.kind == .volume else { return shown.level < 0.5 ? "sun.min.fill" : "sun.max.fill" }
        return switch shown.level {
        case ...0: "speaker.slash.fill"
        case ..<0.34: "speaker.wave.1.fill"
        case ..<0.67: "speaker.wave.2.fill"
        default: "speaker.wave.3.fill"
        }
    }
}

/// `PlayerLevels.volumeView`, in the window but out of sight.
struct HiddenVolumeView: UIViewRepresentable {
    let levels: PlayerLevels

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        view.addSubview(levels.volumeView)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {}
}
