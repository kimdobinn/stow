import StowKit
import SwiftUI

/// The video with YouTube-style controls: tap to show or hide them, double-tap a side to skip
/// 5 s (taps in a row add up), hold for 2×, drag the bar to seek (with the frame there: from the
/// file for a downloaded video, from YouTube's storyboard for a stream), drag the video down to
/// shrink it, up for full screen. In full screen, dragging up or down the left side changes the
/// brightness, the right side the volume (`PlayerLevels`). Chapters break the bar into parts and name the one playing.
/// While a stream loads, its thumbnail shows (dimmed) instead of black; "Listen only" shows it
/// the whole time.
struct PlayerVideoArea: View {
    let controller: PlaybackController
    let fullScreen: Bool
    var onCollapse: () -> Void
    var onFullScreen: (Bool) -> Void
    /// The drag that shrinks the watch page, while it moves (0 when let go).
    var onPull: (CGFloat) -> Void
    var onPullEnd: (CGFloat, CGFloat) -> Void
    @Environment(Shell.self) private var shell
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var visible = true
    @State private var touches = 0
    @State private var skip: Skip?
    @State private var lastTap: (at: Date, forward: Bool)?
    @State private var visibleBeforeTap = true
    @State private var scrubbing: Double?
    @State private var frames = ScrubFrames()
    /// The gear's menu is open: the controls (and with them the menu) stay.
    @State private var menuOpen = false
    /// The chapters sheet (from the chapter's name by the time).
    @State private var chaptersOpen = false

    /// The brightness and volume, in full screen.
    @State private var levels = PlayerLevels()

    /// The break between chapters on the bar, in points.
    static let chapterGap: CGFloat = 2

    /// A run of double-taps on one side.
    private struct Skip: Equatable {
        var forward: Bool
        var seconds: Int
        var at: Date
    }

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                Color.black
                VideoSurface(controller: controller)
                if controller.isStreaming, !controller.hasFirstFrame, controller.error == nil, let item = controller.current {
                    LoadingThumbnail(url: item.video.thumbnailURL, listening: controller.isListening).id(item.id).transition(.opacity)
                }
                if controller.isListening, !visible, !controller.isHolding, scrubbing == nil { listenBadge }
                VideoGestures(onTap: { tapped($0, $1) }, onHold: held, onDrag: dragged, onDragEnd: dragEnded,
                              levels: fullScreen ? levels : nil, onLevelDrag: levelDragged)
                if fullScreen {
                    HiddenVolumeView(levels: levels).frame(width: 0, height: 0)
                }
                if let skip { skipBadge(skip, width: proxy.size.width) }
                if controller.isHolding { holdBadge }
                if controller.isBuffering, !controller.isResolving, scrubbing == nil {
                    ProgressView().controlSize(.large).tint(.white).allowsHitTesting(false)
                        // Only a stall that lasts shows the spinner: it fades in after a moment, so
                        // a brief one doesn't flash it.
                        .transition(.asymmetric(insertion: .opacity.animation(Motion.fade.delay(0.25)),
                                                removal: .opacity.animation(Motion.quick)))
                }
                if controller.isPictureInPictureActive { pictureInPictureNote }
                if controller.isResolving || controller.error != nil {
                    statusOverlay.transition(.opacity)
                } else {
                    if visible, scrubbing == nil, !controller.ended { controls }
                    if controller.ended, scrubbing == nil { doneOverlay.transition(.opacity) }
                    if let scrubbing { scrubPreview(scrubbing, width: proxy.size.width).transition(.opacity) }
                    seekBar(width: proxy.size.width)
                }
                LevelBadge(levels: levels)
            }
            // The end screen, loading and errors fade in and out; the 2× pill too.
            .animation(Motion.fade, value: controller.ended)
            .animation(Motion.fade, value: controller.isResolving)
            // The first picture fades in over the thumbnail.
            .animation(Motion.fade, value: controller.hasFirstFrame)
            .animation(Motion.fade, value: controller.error)
            .animation(Motion.quick, value: controller.isHolding)
            .animation(Motion.fade, value: controller.isListening)
        }
        // The gear's menu (or the chapters) closed: the controls hide 3 s later, as after a tap.
        .onChange(of: menuOpen) { _, open in if !open { touched() } }
        .onChange(of: chaptersOpen) { _, open in if !open { touched() } }
        .sheet(isPresented: $chaptersOpen) {
            ChapterList(chapters: controller.details?.chapters ?? [], controller: controller)
                .presentationDetents([.medium, .large])
                .sheetTheme(repository)
        }
        .task(id: touches) {
            // Controls hide after 3 s of playing untouched.
            try? await Task.sleep(for: .seconds(3))
            if controller.isPlaying, scrubbing == nil, !menuOpen, !chaptersOpen { withAnimation(Motion.controlsOut) { visible = false } }
        }
        .task(id: skip) {
            guard skip != nil else { return }
            try? await Task.sleep(for: .milliseconds(800))
            withAnimation(Motion.fade) { skip = nil }
        }
        .onChange(of: controller.fileURL, initial: true) { _, file in frames.use(file) }
        .onChange(of: controller.isPlaying) { _, playing in
            // Paused from elsewhere (Picture in Picture, the lock screen, a call): the controls fade in.
            if !playing { withAnimation(Motion.controlsIn) { visible = true } }
        }
        .onChange(of: fullScreen, initial: true) { _, on in if on { levels.start() } else { levels.stop() } }
        .onDisappear { levels.stop() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in levels.leaveApp() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in levels.returnToApp() }
        .statusBarHidden(fullScreen)
        .persistentSystemOverlays(fullScreen ? .hidden : .automatic)
    }

    // MARK: - Touches

    private func tapped(_ point: CGPoint, _ size: CGSize) {
        guard !controller.isResolving, controller.error == nil, !controller.ended else { return }
        let now = Date.now
        let forward = point.x > size.width / 2
        let skipping = skip.map { $0.forward == forward && now.timeIntervalSince($0.at) < 0.8 } ?? false
        let doubleTap = lastTap.map { $0.forward == forward && now.timeIntervalSince($0.at) < 0.3 } ?? false
        if skipping || doubleTap {
            // The first tap of the pair showed or hid the controls: put them back as they were.
            if doubleTap && !skipping { withAnimation(Motion.quick) { visible = visibleBeforeTap } }
            controller.skip(forward: forward)
            let previous = skipping ? skip?.seconds ?? 0 : 0
            // The badge fades in, its count ticks up, and each tap sends a ripple across it.
            withAnimation(Motion.quick) {
                skip = Skip(forward: forward, seconds: previous + Int(PlaybackController.skipSeconds), at: now)
            }
            lastTap = nil
        } else {
            visibleBeforeTap = visible
            withAnimation(visible ? Motion.controlsOut : Motion.controlsIn) { visible.toggle() }
            lastTap = (now, forward)
        }
        touches += 1
    }

    private func held(_ down: Bool) {
        if down {
            guard !controller.isResolving, controller.error == nil, !controller.ended else { return }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            withAnimation(Motion.controlsOut) { visible = false }
            controller.beginHold()
        } else {
            controller.endHold()
            lastTap = nil
        }
    }

    /// The controls make way for the picture, whose brightness is being set.
    private func levelDragged() {
        withAnimation(Motion.controlsOut) { visible = false }
        lastTap = nil
    }

    private func dragged(_ distance: CGFloat) {
        // In full screen too: the video moves with the finger before it leaves full screen.
        onPull(max(distance, 0))
    }

    private func dragEnded(_ distance: CGFloat, _ velocity: CGFloat) {
        if fullScreen {
            if distance > 80 || velocity > 1500 { onFullScreen(false) }
            // The watch page settles the video back (it doesn't shrink from full screen).
            onPullEnd(max(distance, 0), velocity)
        } else if distance < -60 || velocity < -1500 {
            onPull(0)
            onFullScreen(true)
        } else {
            onPullEnd(max(distance, 0), velocity)
        }
    }

    private func touched() {
        touches += 1
    }


    // MARK: - Controls

    private var controls: some View {
        ZStack {
            Color.black.opacity(0.45).allowsHitTesting(false)
            VStack(spacing: 0) {
                HStack(spacing: 4) {
                    VideoButton(fullScreen ? "chevron.down" : "chevron.down", label: tr("Minimize")) {
                        if fullScreen { onFullScreen(false) } else { onCollapse() }
                    }
                    // In full screen the watch page's title is hidden, so it goes up here, as on YouTube.
                    if fullScreen, let item = controller.current {
                        fullScreenTitle(item.video).padding(.trailing, 8)
                    } else {
                        Spacer()
                    }
                    // Listening there's no picture to float.
                    if controller.pictureInPicture.isSupported, !controller.isListening {
                        VideoButton("pip.enter", label: tr("Picture in Picture")) { controller.pictureInPicture.toggle() }
                    }
                    VideoSettingsMenu(controller: controller, isOpen: $menuOpen) {
                        Image(systemName: "gearshape")
                            .font(.system(size: 19, weight: .medium))
                            .foregroundStyle(.white)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(controller.isStreaming ? tr("Settings") : tr("Playback speed"))
                }
                .padding(.horizontal, fullScreen ? 16 : 4)
                .padding(.top, fullScreen ? 8 : 2)
                Spacer()
                HStack(spacing: 0) {
                    Text("\(Format.duration(ms: Int(controller.position * 1000))) / \(Format.duration(ms: Int(controller.duration * 1000)))")
                        .font(.caption.weight(.medium).monospacedDigit())
                        .foregroundStyle(.white)
                        .layoutPriority(1)
                    if let chapter = controller.details?.chapter(at: controller.position) {
                        chapterButton(chapter)
                    }
                    Spacer(minLength: 8)
                    VideoButton(fullScreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                                label: fullScreen ? tr("Exit full screen") : tr("Full screen")) {
                        onFullScreen(!fullScreen)
                    }
                }
                .padding(.leading, fullScreen ? 24 : 14)
                .padding(.trailing, fullScreen ? 16 : 4)
                .padding(.bottom, fullScreen ? 34 : 10)
            }
            HStack(spacing: 40) {
                RoundControl("backward.end.fill", label: tr("Previous"), size: 46, enabled: controller.hasPrevious) {
                    controller.previous()
                    touched()
                }
                RoundControl(controller.isPlaying ? "pause.fill" : "play.fill", label: controller.isPlaying ? tr("Pause") : tr("Play"), size: 64) {
                    controller.togglePlay()
                    touched()
                }
                RoundControl("forward.end.fill", label: tr("Next"), size: 46, enabled: controller.hasNext) {
                    controller.next()
                    touched()
                }
            }
        }
        .transition(.opacity)
    }

    /// The title and channel by the minimize button, in full screen.
    private func fullScreenTitle(_ video: Video) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(video.title)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
            if !video.channelTitle.isEmpty {
                Text(video.channelTitle)
                    .font(.system(size: 13))
                    .foregroundStyle(.white.opacity(0.75))
            }
        }
        .lineLimit(1)
        .truncationMode(.tail)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    /// " · Intro ›" after the time, as on YouTube: opens the chapters.
    private func chapterButton(_ chapter: Chapter) -> some View {
        Button {
            chaptersOpen = true
            touched()
        } label: {
            HStack(spacing: 3) {
                Text("·")
                Text(chapter.title.isEmpty ? tr("Chapters") : chapter.title).lineLimit(1)
                Image(systemName: "chevron.right").font(.system(size: 9, weight: .bold))
            }
            .font(.caption.weight(.medium))
            .foregroundStyle(.white)
            .padding(.leading, 5)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(tr("Chapter: %@", chapter.title))
        .accessibilityHint(tr("Shows the chapters"))
    }

    private var statusOverlay: some View {
        ZStack(alignment: .topLeading) {
            VStack(spacing: 12) {
                if let error = controller.error {
                    Text(error)
                        .font(.footnote)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .lineLimit(4)
                    DarkPill(tr("Try again"), systemImage: "arrow.clockwise") { controller.retry() }
                } else {
                    ProgressView().controlSize(.large).tint(.white)
                    Text(tr("Getting the video from YouTube…"))
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.8))
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            VideoButton("chevron.down", label: tr("Minimize")) {
                if fullScreen { onFullScreen(false) } else { onCollapse() }
            }
            .padding(4)
        }
    }

    /// The end of a video: no countdown into the next one, just a calm stop.
    private var doneOverlay: some View {
        VStack(spacing: 0) {
            Image(systemName: "checkmark").font(.system(size: 28, weight: .semibold)).foregroundStyle(.white)
            Text(tr("You're done")).font(.callout.weight(.medium)).foregroundStyle(.white).padding(.top, 6)
            HStack(spacing: 10) {
                DarkPill(tr("Replay"), systemImage: "arrow.counterclockwise") { controller.resume() }
                DarkPill(tr("Close"), systemImage: "xmark") { shell.closePlayer() }
            }
            .padding(.top, 14)
            if controller.hasNext, let next = controller.upNext.first {
                Button { controller.next() } label: {
                    Text(tr("Next: %@", next.video.title))
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.75))
                        .lineLimit(1)
                        .padding(6)
                }
                .buttonStyle(.plain)
                .padding(.top, 10)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(.black.opacity(0.8))
        .overlay(alignment: .topLeading) {
            VideoButton("chevron.down", label: fullScreen ? tr("Exit full screen") : tr("Minimize")) {
                if fullScreen { onFullScreen(false) } else { onCollapse() }
            }
            .padding(.horizontal, fullScreen ? 16 : 4)
            .padding(.top, fullScreen ? 8 : 2)
        }
    }

    /// While listening with the controls hidden: what's on, over the thumbnail.
    private var listenBadge: some View {
        Label(tr("Listen only"), systemImage: "headphones")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(.white)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(.black.opacity(0.55), in: Capsule())
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, fullScreen ? 24 : 14)
            .allowsHitTesting(false)
            .transition(.opacity)
    }

    private var pictureInPictureNote: some View {
        VStack(spacing: 8) {
            Image(systemName: "pip").font(.system(size: 30))
            Text(tr("Playing in Picture in Picture")).font(.footnote)
        }
        .foregroundStyle(.white.opacity(0.7))
        .allowsHitTesting(false)
    }

    /// YouTube's half-moon on the tapped side: a ripple for each tap, three arrows lighting up one
    /// after another, and the running total.
    private func skipBadge(_ skip: Skip, width: CGFloat) -> some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: skip.forward ? 1000 : 0, bottomLeadingRadius: skip.forward ? 1000 : 0,
                                           bottomTrailingRadius: skip.forward ? 0 : 1000, topTrailingRadius: skip.forward ? 0 : 1000)
        return VStack(spacing: 6) {
            SkipArrows(forward: skip.forward)
            Text(tr("%@ seconds", skip.seconds))
                .font(.footnote.weight(.medium))
                .contentTransition(.numericText(value: Double(skip.seconds)))
        }
        .foregroundStyle(.white)
        .frame(width: width / 2.4)
        .frame(maxHeight: .infinity)
        .background {
            ZStack {
                shape.fill(.white.opacity(0.16))
                // A new one for each tap (`at` changes), so each tap ripples.
                if !reduceMotion { SkipRipple().id(skip.at) }
            }
            .clipShape(shape)
        }
        .frame(maxWidth: .infinity, alignment: skip.forward ? .trailing : .leading)
        .allowsHitTesting(false)
        // The other side is another badge: it fades in there rather than sliding across.
        .id(skip.forward)
        .transition(.opacity)
    }

    /// The pill at the top while held: fades down into place, its arrows pulsing.
    private var holdBadge: some View {
        Label("2×", systemImage: "forward.fill")
            .labelStyle(TrailingIconLabelStyle())
            .symbolEffect(.pulse, isActive: !reduceMotion)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(.white)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(.black.opacity(0.55), in: Capsule())
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, fullScreen ? 24 : 14)
            .allowsHitTesting(false)
            .transition(.opacity.combined(with: .offset(y: reduceMotion ? 0 : -8)))
    }

    // MARK: - Seeking

    /// How far the bar stays in from each side: in full screen the video runs to the screen's
    /// edges, and a bar that did too would go under the rounded corners (its ends and the dot cut
    /// off). This lines it up with the time under it; in the page it runs edge to edge, as on YouTube.
    private var seekInset: CGFloat { fullScreen ? 24 : 0 }

    /// The bar: thin along the bottom, with a dot while the controls show. A drag moves from
    /// where the video is (not where the finger lands), like YouTube; a tap jumps there.
    /// `fullWidth` is the video's; the bar is that less `seekInset` on each side.
    private func seekBar(width fullWidth: CGFloat) -> some View {
        let width = max(fullWidth - 2 * seekInset, 1)
        let fraction = scrubbing ?? controller.fraction
        let bufferedFraction = controller.duration > 0 ? min(controller.buffered / controller.duration, 1) : 0
        let showDot = visible || scrubbing != nil
        let barHeight: CGFloat = showDot ? 3 : 2
        let dot: CGFloat = scrubbing != nil ? 16 : 12
        let segments = Chapter.segments(controller.details?.chapters ?? [], duration: controller.duration)
        return ZStack(alignment: .leading) {
            ZStack(alignment: .leading) {
                Rectangle().fill(.white.opacity(0.3)).frame(height: barHeight)
                Rectangle().fill(.white.opacity(0.5)).frame(width: width * bufferedFraction, height: barHeight)
                Rectangle().fill(colors.accent).frame(width: width * fraction, height: barHeight)
            }
            .frame(width: width, height: barHeight, alignment: .leading)
            // Chapters: small breaks in the bar where each starts.
            .mask { ChapterBreaks(segments: segments, gap: Self.chapterGap) }
            // Full screen, like YouTube: no line over the picture while the controls are hidden (a tap
            // brings both back). In the page, the thin line stays under the video.
            .opacity(fullScreen && !showDot ? 0 : 1)
            if showDot {
                Circle().fill(colors.accent).frame(width: dot, height: dot)
                    .offset(x: width * fraction - dot / 2)
            }
        }
        .frame(width: width, height: 28)
        .contentShape(Rectangle())
        .gesture(scrubGesture(width: width))
        .padding(.horizontal, seekInset)
        .frame(maxHeight: .infinity, alignment: .bottom)
        // Across the video's bottom edge, as on YouTube; lifted clear of the edge in full screen.
        .offset(y: fullScreen ? -16 : 13)
        .accessibilityElement()
        .accessibilityLabel(tr("Position"))
        .accessibilityValue(Format.duration(ms: Int(controller.position * 1000)))
        .accessibilityAdjustableAction { direction in
            controller.skip(forward: direction == .increment)
        }
    }

    @State private var scrubStart: Double = 0
    @State private var scrubMoved = false

    private func scrubGesture(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                if scrubbing == nil {
                    scrubStart = controller.fraction
                    scrubMoved = false
                    // Touching the bar: the dot grows, the controls fade out and the preview fades
                    // in. The moves after this follow the finger without animation.
                    withAnimation(Motion.quick) { scrubbing = scrubStart }
                    showPreview(at: scrubStart)
                }
                if abs(value.translation.width) > 4 { scrubMoved = true }
                if scrubMoved {
                    let at = min(max(scrubStart + value.translation.width / max(width, 1), 0), 1)
                    scrubbing = at
                    showPreview(at: at)
                }
                touches += 1
            }
            .onEnded { value in
                if scrubMoved, let scrubbing {
                    controller.seek(to: scrubbing * controller.duration)
                } else if visible {
                    controller.seek(to: min(max(value.location.x / max(width, 1), 0), 1) * controller.duration)
                } else {
                    withAnimation(Motion.controlsIn) { visible = true }
                }
                withAnimation(Motion.quick) { scrubbing = nil }
                touches += 1
            }
    }

    /// The frame at `at` (0…1): from the file, else from the storyboard.
    private func showPreview(at: Double) {
        let seconds = at * controller.duration
        if controller.fileURL != nil {
            frames.show(seconds)
        } else {
            controller.storyboardFrames.show(seconds)
        }
    }

    /// While scrubbing: the frame there (from the file, or the stream's storyboard), the chapter
    /// and the time, above the bar.
    private func scrubPreview(_ at: Double, width: CGFloat) -> some View {
        let boxWidth: CGFloat = fullScreen ? 200 : 150
        // Centered over the dot, which sits `seekInset` in from the sides.
        let dotX = seekInset + (width - 2 * seekInset) * at
        let x = min(max(dotX - boxWidth / 2, 8), max(width - boxWidth - 8, 8))
        let fromFile = controller.fileURL != nil
        let chapter = controller.details?.chapter(at: at * controller.duration)
        return VStack(spacing: 4) {
            if fromFile || controller.details?.storyboard != nil {
                RoundedRectangle(cornerRadius: 8)
                    .fill(.black)
                    .overlay {
                        if fromFile, let image = frames.image {
                            Image(uiImage: image).resizable().scaledToFill()
                        } else if !fromFile, let image = controller.storyboardFrames.image {
                            Image(uiImage: image).resizable().scaledToFit()
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(.white, lineWidth: 1.5) }
                    .frame(width: boxWidth, height: boxWidth * 9 / 16)
            }
            if let chapter, !chapter.title.isEmpty {
                Text(chapter.title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .shadow(color: .black.opacity(0.7), radius: 3)
            }
            Text(Format.duration(ms: Int(at * controller.duration * 1000)))
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(.white)
                .shadow(color: .black.opacity(0.7), radius: 3)
        }
        .frame(width: boxWidth)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
        .offset(x: x)
        .padding(.bottom, fullScreen ? 52 : 20)
        .allowsHitTesting(false)
    }
}

/// The seek bar's mask: the whole bar, or with chapters, each chapter's part with a small break
/// between them.
private struct ChapterBreaks: View {
    let segments: [ClosedRange<Double>]
    let gap: CGFloat

    var body: some View {
        Canvas { context, size in
            guard !segments.isEmpty else {
                context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.black))
                return
            }
            for span in Chapter.spans(segments, width: size.width, gap: gap) {
                context.fill(Path(CGRect(x: span.lowerBound, y: 0, width: span.upperBound - span.lowerBound, height: size.height)),
                             with: .color(.black))
            }
        }
    }
}

/// A stream's thumbnail while it's looked up and buffers, dimmed under the spinner, in the
/// video's 16:9 (YouTube's 4:3 thumbnails carry bars, which this crops). Listening it stays,
/// dimmed less: it's what there is to see.
private struct LoadingThumbnail: View {
    let url: String?
    var listening = false

    var body: some View {
        RemoteImage(url)
            .aspectRatio(16 / 9, contentMode: .fit)
            .overlay(Color.black.opacity(listening ? 0.2 : 0.45))
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// A white icon button over the video.
struct VideoButton: View {
    let systemImage: String
    let label: String
    let action: () -> Void

    init(_ systemImage: String, label: String, action: @escaping () -> Void) {
        self.systemImage = systemImage
        self.label = label
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(.white)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(label)
    }
}

/// Play, pause, previous and next: a dark disc in the middle of the video.
private struct RoundControl: View {
    let systemImage: String
    let label: String
    let size: CGFloat
    var enabled = true
    let action: () -> Void

    init(_ systemImage: String, label: String, size: CGFloat, enabled: Bool = true, action: @escaping () -> Void) {
        self.systemImage = systemImage
        self.label = label
        self.size = size
        self.enabled = enabled
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: size * 0.42))
                .foregroundStyle(enabled ? .white : .white.opacity(0.3))
                // Play and pause morph into each other.
                .contentTransition(.symbolEffect(.replace))
                .animation(Motion.quick, value: systemImage)
                .frame(width: size, height: size)
                .background(.black.opacity(0.35), in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(PressableStyle())
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

/// A light capsule on the dark video.
struct DarkPill: View {
    let label: String
    let systemImage: String
    let action: () -> Void

    init(_ label: String, systemImage: String, action: @escaping () -> Void) {
        self.label = label
        self.systemImage = systemImage
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Label(label, systemImage: systemImage)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(.white.opacity(0.18), in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(PressableStyle())
    }
}

/// The gear on the video, as on YouTube: the quality of a stream, "Listen only" and the playback
/// speed. A downloaded video is one fixed file, so it has the speed alone.
struct VideoSettingsMenu<Label: View>: View {
    let controller: PlaybackController
    /// Whether the menu is open. A binding, not a closure: the controls redraw as the time ticks,
    /// and a closure would make this menu look changed each time, which closes its submenus.
    @Binding var isOpen: Bool
    @ViewBuilder var label: Label

    var body: some View {
        if controller.isStreaming {
            Menu {
                Group {
                    // Listening there's no picture to pick a quality for.
                    if !controller.isListening { QualityPicker(controller: controller) }
                    if controller.canListen {
                        Toggle(isOn: Binding(get: { controller.isListening }, set: { controller.setListening($0) })) {
                            Text(tr("Listen only"))
                            Text(tr("Just the sound, for this video. Uses much less data."))
                            Image(systemName: "headphones")
                        }
                    }
                    Picker(selection: Binding(get: { controller.speed }, set: { controller.setSpeed($0) })) {
                        ForEach(Prefs.playbackSpeeds, id: \.self) { speed in
                            Text(SpeedMenu<EmptyView>.name(speed)).tag(speed)
                        }
                    } label: {
                        Text(tr("Playback speed"))
                        Text(SpeedMenu<EmptyView>.name(controller.speed))
                        Image(systemName: "gauge.with.dots.needle.67percent")
                    }
                    .pickerStyle(.menu)
                }
                .onAppear { isOpen = true }
                .onDisappear { isOpen = false }
            } label: {
                label
            }
        } else {
            SpeedMenu(controller: controller, isOpen: $isOpen) { label }
        }
    }
}

/// The stream's quality, for this video. YouTube's HLS can take any (Auto says what it's at); a
/// stream that is one fixed file lists just the one it has.
private struct QualityPicker: View {
    let controller: PlaybackController

    var body: some View {
        if controller.isAdaptive {
            Picker(selection: Binding(get: { controller.quality }, set: { controller.setQuality($0) })) {
                ForEach(StreamQuality.allCases) { quality in
                    Text(name(quality)).tag(quality)
                }
            } label: {
                Text(tr("Quality"))
                Text(name(controller.quality))
                Image(systemName: "slider.horizontal.3")
            }
            .pickerStyle(.menu)
        } else if let height = controller.fixedHeight ?? controller.playingHeight {
            Picker(selection: .constant(height)) {
                Text(StreamQuality.name(height: height)).tag(height)
            } label: {
                Text(tr("Quality"))
                Text(tr("%@, the only one this video has", StreamQuality.name(height: height)))
                Image(systemName: "slider.horizontal.3")
            }
            .pickerStyle(.menu)
        }
    }

    private func name(_ quality: StreamQuality) -> String {
        guard quality == .auto, let height = controller.playingHeight else { return quality.label }
        return tr("Auto (%@)", StreamQuality.name(height: height))
    }
}

/// Playback speed, with a check by the one in use.
struct SpeedMenu<Label: View>: View {
    let controller: PlaybackController
    /// Whether the menu is open. A binding, not a closure: the controls redraw as the time ticks,
    /// and a closure would make this menu look changed each time, which closes its submenus.
    @Binding var isOpen: Bool
    @ViewBuilder var label: Label

    var body: some View {
        Menu {
            Picker(tr("Playback speed"), selection: Binding(get: { controller.speed }, set: { controller.setSpeed($0) })) {
                ForEach(Prefs.playbackSpeeds, id: \.self) { speed in
                    Text(Self.name(speed)).tag(speed)
                }
            }
            .onAppear { isOpen = true }
            .onDisappear { isOpen = false }
        } label: {
            label
        }
    }

    static func name(_ speed: Double) -> String {
        speed == 1 ? tr("Normal") : "\(speed.formatted(.number.precision(.fractionLength(0...2))))×"
    }
}

/// A ring of light spreading across the skip badge from a tap, once.
private struct SkipRipple: View {
    @State private var spread = false

    var body: some View {
        Circle()
            .fill(.white.opacity(spread ? 0 : 0.35))
            .scaleEffect(spread ? 1.2 : 0.5)
            .onAppear { withAnimation(.easeOut(duration: 0.45)) { spread = true } }
    }
}

/// YouTube's three arrows on the skip badge, lit one after another in the skip's direction.
private struct SkipArrows: View {
    let forward: Bool

    var body: some View {
        PhaseAnimator([0, 1, 2]) { lit in
            HStack(spacing: 1) {
                ForEach(0..<3, id: \.self) { index in
                    Image(systemName: "play.fill")
                        .font(.system(size: 11))
                        .opacity(index == lit ? 1 : 0.35)
                }
            }
        } animation: { _ in
            .easeInOut(duration: 0.15)
        }
        // Mirrored for back: pointing left, lighting up leftward.
        .scaleEffect(x: forward ? 1 : -1)
        .accessibilityHidden(true)
    }
}

private struct TrailingIconLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) {
            configuration.title
            configuration.icon.imageScale(.small)
        }
    }
}
