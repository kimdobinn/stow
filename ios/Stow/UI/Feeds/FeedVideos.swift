import StowKit
import SwiftUI

/// A feed's measurements at each video size, in points at the usual text size. The feeds are laid
/// out with them, and the preview in Settings › Video size is drawn from them (pure, so tested).
nonisolated enum FeedLayout {
    /// Between a video and the screen's edge, and between two videos side by side.
    static let margin: CGFloat = 16
    static let gap: CGFloat = 12
    /// A list row's thumbnail (as `VideoRow`'s).
    static let rowThumbnailWidth: CGFloat = 156

    /// Above and below the thumbnail, down to the next video: the title, the line under it and the space around them.
    private static let largeAbove: CGFloat = 8, largeBelow: CGFloat = 90
    private static let mediumAbove: CGFloat = 8, mediumBelow: CGFloat = 86
    private static let smallAround: CGFloat = 16

    /// A video's thumbnail on a screen `width` wide.
    static func thumbnail(_ size: VideoSize, width: CGFloat) -> CGSize {
        let across: CGFloat = switch size {
        case .large: width - 2 * margin
        case .medium: (width - 2 * margin - gap) / 2
        case .small: rowThumbnailWidth
        }
        return CGSize(width: max(0, across), height: max(0, across) * 9 / 16)
    }

    /// From the top of one row of videos to the top of the next (a row holds `size.columns` videos).
    static func rowHeight(_ size: VideoSize, width: CGFloat) -> CGFloat {
        let picture = thumbnail(size, width: width).height
        return switch size {
        case .large: largeAbove + picture + largeBelow
        case .medium: mediumAbove + picture + mediumBelow
        case .small: picture + smallAround
        }
    }
}

/// A feed's videos at the size picked in Settings › Video size: one across (as YouTube), two
/// across, or a list. For Home, Subscriptions and search results; inside a LazyVStack or a List
/// (`inList`: each row edge to edge, without separators).
struct FeedVideos: View {
    let items: [VideoItem]
    let actions: VideoActions
    var inList = false
    @Environment(Repository.self) private var repository

    var body: some View {
        let size = repository.prefs.videoSize
        switch size {
        case .large:
            ForEach(items) { VideoCard(item: $0, actions: actions).feedRow(inList) }
        case .medium:
            ForEach(size.rows(items), id: \.[0].id) { row in
                HStack(alignment: .top, spacing: FeedLayout.gap) {
                    ForEach(row) { CompactVideoCard(item: $0, actions: actions) }
                    // An odd one out keeps its half of the row.
                    ForEach(row.count..<size.columns, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 1) }
                }
                .padding(.horizontal, FeedLayout.margin)
                .feedRow(inList)
            }
        case .small:
            ForEach(items) { VideoRow(item: $0, actions: actions, compact: true).feedRow(inList) }
        }
    }
}

private extension View {
    @ViewBuilder func feedRow(_ inList: Bool) -> some View {
        if inList { plainListRow() } else { self }
    }
}

/// Half a row of the feed at the Medium size: the thumbnail with the download disc, the title
/// and the channel under it. No channel picture; the channel is a tap away in the menu.
struct CompactVideoCard: View {
    let item: VideoItem
    let actions: VideoActions
    @Environment(\.calm) private var calm
    @Environment(\.stowColors) private var colors

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !calm {
                Thumbnail(item: item, cornerRadius: 10)
                    .overlay(alignment: .topTrailing) { DownloadDisc(item: item, actions: actions, size: 34).padding(2) }
            }
            HStack(alignment: .top, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.video.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    Text(Format.meta(item, withDuration: calm))
                        .font(.caption)
                        .foregroundStyle(colors.secondaryText)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    if item.isDownloading || item.state == .failed {
                        DownloadStatus(item: item)
                    }
                    if calm && item.progress > 0.01 { WatchedLine(fraction: item.progress) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .animation(Motion.fade, value: item.state)
                // Its dots at the card's edge: the button itself is wider, for the finger.
                VideoMoreButton(item: item, actions: actions).padding(.top, -12).padding(.trailing, -10)
            }
        }
        .padding(.top, 8)
        .padding(.bottom, 14)
        .frame(maxWidth: .infinity, alignment: .topLeading)
        .contentShape(Rectangle())
        .onTapGesture { actions.play(item) }
        .contextMenu { VideoMenuItems(item: item, actions: actions) }
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: tr("Play")) { actions.play(item) }
        .prefetchPlace(item.id)
    }
}

/// Grey stand-ins for a feed still loading (search results), in the shape of the size picked.
struct FeedPlaceholders: View {
    var inList = false
    @Environment(Repository.self) private var repository

    var body: some View {
        switch repository.prefs.videoSize {
        case .large:
            ForEach(0..<3, id: \.self) { PlaceholderVideo(card: true, label: $0 == 0 ? tr("Loading") : nil).feedRow(inList) }
        case .medium:
            ForEach(0..<3, id: \.self) { CompactPlaceholderRow(label: $0 == 0 ? tr("Loading") : nil).feedRow(inList) }
        case .small:
            ForEach(0..<6, id: \.self) { PlaceholderVideo(label: $0 == 0 ? tr("Loading") : nil).feedRow(inList) }
        }
    }
}

private struct CompactPlaceholderRow: View {
    var label: String?
    @Environment(\.stowColors) private var colors
    @Environment(\.calm) private var calm
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(alignment: .top, spacing: FeedLayout.gap) {
            ForEach(0..<2, id: \.self) { _ in
                VStack(alignment: .leading, spacing: 8) {
                    if !calm {
                        RoundedRectangle(cornerRadius: 10, style: .continuous).fill(colors.chip).aspectRatio(16 / 9, contentMode: .fit)
                    }
                    RoundedRectangle(cornerRadius: 4).fill(colors.chip).frame(height: 13)
                    RoundedRectangle(cornerRadius: 4).fill(colors.chip).frame(width: 90, height: 11)
                }
                .padding(.top, 8)
                .padding(.bottom, 22)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(.horizontal, FeedLayout.margin)
        .phaseAnimator(reduceMotion ? [false] : [false, true]) { content, dimmed in
            content.opacity(dimmed ? 0.5 : 1)
        } animation: { _ in
            .easeInOut(duration: 0.9)
        }
        .accessibilityElement()
        .accessibilityLabel(label ?? "")
        .accessibilityHidden(label == nil)
    }
}
