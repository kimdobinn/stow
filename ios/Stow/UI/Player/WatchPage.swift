import StowKit
import SwiftUI

/// The watch page, over the whole app while it's open: the video, its title, views and date, the
/// channel, the actions (watched, download, save, share, speed, delete), the description and
/// chapters, the comments and Up next. Drag the video down (or tap the chevron) to shrink it into
/// the mini player; turn the phone, drag the video up or tap the full screen button for full screen.
struct WatchPage: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(PlaybackController.self) private var controller
    @Environment(\.stowColors) private var colors
    /// How far the video is pulled down. Read only by the small modifiers that move and fade the
    /// page, so following the finger doesn't redraw the page itself on every frame.
    @State private var drag = PageDrag()
    @State private var confirmDelete = false

    var body: some View {
        GeometryReader { proxy in
            let fullScreen = proxy.size.width > proxy.size.height
            Group {
                if fullScreen {
                    video(fullScreen: true, height: proxy.size.height)
                        .ignoresSafeArea()
                } else {
                    VStack(spacing: 0) {
                        video(fullScreen: false, height: proxy.size.height)
                            .aspectRatio(16 / 9, contentMode: .fit)
                            .zIndex(1)
                        details
                            .modifier(PullFade(drag: drag))
                    }
                    .background(colors.background)
                }
            }
            .background { if !fullScreen { colors.background.ignoresSafeArea() } }
            .modifier(PullOffset(drag: drag, shrinks: !fullScreen))
            // In full screen the black stays put while the video moves, so nothing of the app
            // shows above it.
            .background { if fullScreen { Color.black.ignoresSafeArea() } }
        }
        .onAppear { Orientation.allowLandscape(true) }
        .onDisappear { Orientation.allowLandscape(false) }
        .confirmationDialog(tr("Delete from downloads?"), isPresented: $confirmDelete, titleVisibility: .visible) {
            Button(tr("Delete"), role: .destructive) {
                if let item = controller.current { shell.actions.delete(item) }
            }
        }
    }

    private func video(fullScreen: Bool, height: CGFloat) -> some View {
        // The page follows the finger exactly (half as far in full screen), and when let go
        // either settles back or shrinks away, carrying on at the finger's speed.
        let factor = fullScreen ? MotionRules.fullScreenPullFactor : 1
        return PlayerVideoArea(
            controller: controller,
            fullScreen: fullScreen,
            onCollapse: { collapse() },
            onFullScreen: { Orientation.setFullScreen($0) },
            onPull: { drag.pull = $0 * factor },
            onPullEnd: { distance, velocity in
                if !fullScreen, MotionRules.collapses(pull: distance, velocity: velocity) {
                    collapse(velocity: velocity, height: height)
                } else {
                    withAnimation(Motion.settle(from: drag.pull, to: 0, velocity: velocity * factor)) { drag.pull = 0 }
                }
            }
        )
    }

    /// Shrinks the page into the mini player. The pull is left as it is: the page slides on
    /// from where the finger left it (and starts again at the top the next time it opens).
    private func collapse(velocity: CGFloat = 0, height: CGFloat = 0) {
        let animation = velocity > 0 && height > 0 ? Motion.settle(from: 0, to: height, velocity: velocity) : Motion.player
        withAnimation(animation) {
            shell.playerExpanded = false
        }
    }

    // MARK: - Under the video

    @ViewBuilder private var details: some View {
        if let item = controller.current {
            // Up next plays within the same queue; opening a channel shrinks the player first.
            let actions = shell.actions.playing { controller.jump(to: $0.id) }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    header(item)
                    channelRow(item)
                    actionPills(item)
                    // Known with the stream (or looked up beside a download): it fades in when it comes.
                    if let details = controller.details, details.description?.isEmpty == false || details.likeCount != nil {
                        DescriptionCard(item: item, details: details) { controller.seek(to: $0) }
                            .transition(.opacity)
                    }
                    if let chapters = controller.details?.chapters, !chapters.isEmpty {
                        ChaptersSection(chapters: chapters, controller: controller)
                            .transition(.opacity)
                    }
                    CommentsCard(video: item.video).id(item.id)
                    // What you queued plays first, then the rest of the list.
                    let queued = controller.queuedUpNext
                    if !queued.isEmpty {
                        SectionHeader(text: tr("Queue · %@", queued.count)) { clearQueueButton }
                        ForEach(queued) { VideoRow(item: $0, actions: queueActions(actions)) }
                    }
                    let later = controller.laterUpNext
                    if !later.isEmpty {
                        SectionHeader(tr("Up next"))
                        ForEach(later) { VideoRow(item: $0, actions: actions) }
                    }
                }
                .padding(.bottom, 24)
                .animation(Motion.fade, value: controller.details)
                // Queued, moved or taken out: the rows slide into their new places.
                .animation(Motion.standard, value: controller.queue)
            }
            .scrollIndicators(.hidden)
        } else {
            Spacer()
        }
    }

    /// A queued video's menu also takes it out of the queue.
    private func queueActions(_ actions: VideoActions) -> VideoActions {
        var queued = actions
        queued.removeFromQueue = { [controller] in controller.removeFromQueue($0.id) }
        return queued
    }

    private var clearQueueButton: some View {
        Button {
            controller.clearQueue()
            shell.notify(tr("Queue cleared"))
        } label: {
            Text(tr("Clear"))
                .font(.footnote.weight(.medium))
                .foregroundStyle(colors.text)
                .padding(.horizontal, 8)
                .frame(minHeight: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(tr("Clear the queue"))
    }

    private func header(_ item: VideoItem) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(item.video.title)
                .font(.title3.weight(.semibold))
                .foregroundStyle(colors.text)
                .textSelection(.enabled)
            // The player knows the length once it loads, when the listing didn't say; the views
            // and exact date come with the details.
            let length = item.durationMs > 0 ? item.durationMs : Int(controller.duration * 1000)
            Text(WatchLine.line(item, details: controller.details, length: length))
                .font(.footnote)
                .foregroundStyle(colors.secondaryText)
                .contentTransition(.opacity)
        }
        .padding(.horizontal, 16)
        .padding(.top, 14)
        .padding(.bottom, 10)
    }

    private func channelRow(_ item: VideoItem) -> some View {
        let channel = repository.channel(item.video.channelId)
        return Button {
            shell.openChannel(item.video.channelId)
        } label: {
            HStack(spacing: 12) {
                ChannelAvatar(url: channel?.avatarURL ?? repository.avatars[item.video.channelId], name: item.video.channelTitle, size: 40)
                VStack(alignment: .leading, spacing: 1) {
                    Text(item.video.channelTitle)
                        .font(.callout.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .lineLimit(1)
                    if let channel {
                        Text(Format.count(channel.recent.count, "recent video"))
                            .font(.footnote)
                            .foregroundStyle(colors.secondaryText)
                    }
                }
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(item.video.channelId.isEmpty)
    }

    private func actionPills(_ item: VideoItem) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                // Only with an account to like with.
                if repository.canLike { LikePill(item: item) }
                PillButton(label: item.watched ? tr("Watched") : tr("Mark watched"), systemImage: item.watched ? "checkmark" : nil) {
                    shell.actions.setWatched(item, !item.watched)
                }
                if item.isDownloading {
                    PillButton(label: downloadingLabel(item), systemImage: "arrow.down.circle") {
                        shell.actions.delete(item)
                    }
                    // The percent ticks up instead of jumping.
                    .contentTransition(.numericText())
                    .animation(Motion.quick, value: item.local?.progress)
                    .accessibilityHint(tr("Stops the download"))
                } else if !item.isPlayable {
                    PillButton(label: item.state == .failed ? tr("Retry download") : tr("Download"), systemImage: "arrow.down.to.line", filled: true) {
                        shell.actions.download(item)
                    }
                }
                PillButton(label: tr("Save"), systemImage: "text.badge.plus") { shell.actions.saveToPlaylist(item) }
                SharePill(item: item, controller: controller)
                SpeedMenu(controller: controller, isOpen: .constant(false)) {
                    HStack(spacing: 6) {
                        Image(systemName: "gauge.with.dots.needle.67percent")
                        Text(controller.speed == 1 ? tr("Speed") : SpeedMenu<EmptyView>.name(controller.speed))
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(colors.text)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 40)
                    .background(colors.chip, in: Capsule())
                }
                if item.isPlayable {
                    PillButton(label: tr("Delete"), systemImage: "trash") { confirmDelete = true }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            // A pill changing (watched, downloading, downloaded) flips quickly and the row
            // closes up around it.
            .animation(Motion.brisk, value: item.watched)
            .animation(Motion.brisk, value: item.state)
        }
    }

    private func downloadingLabel(_ item: VideoItem) -> String {
        item.state == .downloading ? tr("Downloading %@%", item.local?.progress ?? 0) : DownloadText.waiting(item, hold: repository.downloads.hold)
    }
}

/// The watch page's pull, apart from the page so only what moves redraws while it follows the finger.
@MainActor @Observable
private final class PageDrag {
    var pull: CGFloat = 0
}

/// Moves the page down with the pull and, upright, shrinks it a little toward the mini player.
private struct PullOffset: ViewModifier {
    let drag: PageDrag
    let shrinks: Bool

    func body(content: Content) -> some View {
        content
            .scaleEffect(shrinks ? MotionRules.pageScale(pull: drag.pull) : 1, anchor: .top)
            .offset(y: drag.pull)
    }
}

/// Fades what's under the video as the page is pulled down.
private struct PullFade: ViewModifier {
    let drag: PageDrag

    func body(content: Content) -> some View {
        content.opacity(MotionRules.detailsOpacity(pull: drag.pull))
    }
}

/// YouTube's thumb, first among the watch page's actions: the number of likes when the video's
/// details have it, filled in once you've given yours. Whether it's liked is asked of YouTube once
/// the video plays (so it doesn't hold up its start); a tap shows at once and goes back if YouTube
/// didn't take it.
private struct LikePill: View {
    let item: VideoItem
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(PlaybackController.self) private var playback
    @Environment(\.stowColors) private var colors

    /// The video has started (or isn't streamed, or failed): the lookup goes before this.
    private var started: Bool { !playback.isStreaming || playback.hasFirstFrame || playback.error != nil }

    var body: some View {
        let liked = repository.likes[item.id] == .liked
        let count = playback.current?.id == item.id ? playback.details?.likeCount ?? 0 : 0
        PillButton(label: count > 0 ? Format.shortCount(count) : tr("Like"), systemImage: liked ? "hand.thumbsup.fill" : "hand.thumbsup",
                   imageTint: liked ? colors.accent : nil) {
            shell.setLiked(item, !liked)
        }
        .accessibilityLabel(liked ? tr("Liked") : tr("Like"))
        .animation(Motion.brisk, value: liked)
        .task(id: "\(item.id)/\(started)") {
            if started { repository.loadLike(item.id) }
        }
    }
}
