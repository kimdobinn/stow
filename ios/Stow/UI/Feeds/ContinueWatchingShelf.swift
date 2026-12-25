import StowKit
import SwiftUI

/// Home's "Continue watching": the videos you stopped partway through, latest first, in a row
/// that scrolls sideways like YouTube's shelves. A tap picks up where you left off; the ⋯ menu
/// (or a long press) can take one off the row. Nothing shows when there's nothing to continue.
struct ContinueWatchingShelf: View {
    let items: [VideoItem]
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        if !items.isEmpty {
            let actions = shell.actions.playing { shell.play(items, start: $0) }
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Continue watching"))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(colors.text)
                    .padding(.horizontal, 16)
                    .accessibilityAddTraits(.isHeader)
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(items) { item in
                            ShelfCard(item: item, actions: actions) { remove(item) }
                                .transition(.opacity.combined(with: .scale(scale: 0.9)))
                        }
                    }
                    .scrollTargetLayout()
                    .padding(.horizontal, 16)
                }
                .scrollTargetBehavior(.viewAligned)
                // A card taken off the row fades and the rest close the gap.
                .animation(Motion.standard, value: items.map(\.id))
            }
            .padding(.top, 8)
            .padding(.bottom, 16)
            .motionTransition(.opacity.combined(with: .move(edge: .top)))
        }
    }

    private func remove(_ item: VideoItem) {
        withAnimation(Motion.standard) { repository.removeFromContinueWatching(item.id) }
        shell.notify(tr("Removed from Continue watching"))
    }
}

/// One video on the shelf: the thumbnail with how far you got, the title and channel under it.
private struct ShelfCard: View {
    let item: VideoItem
    let actions: VideoActions
    let onRemove: () -> Void
    @Environment(\.calm) private var calm
    @Environment(\.stowColors) private var colors

    static let width: CGFloat = 236

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !calm {
                Thumbnail(item: item, cornerRadius: 12)
            }
            HStack(alignment: .top, spacing: 0) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(item.video.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    Text(item.video.channelTitle)
                        .font(.footnote)
                        .foregroundStyle(colors.secondaryText)
                        .lineLimit(1)
                    if calm { WatchedLine(fraction: item.progress) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Menu {
                    menuItems
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(colors.secondaryText)
                        .frame(width: 32, height: 36)
                        .contentShape(Rectangle())
                }
                .padding(.top, -8)
                .padding(.trailing, -8)
                .accessibilityLabel(tr("More"))
            }
        }
        .frame(width: Self.width, alignment: .topLeading)
        .contentShape(Rectangle())
        .onTapGesture { actions.play(item) }
        .contextMenu { menuItems }
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: tr("Play")) { actions.play(item) }
        .accessibilityAction(named: tr("Remove from Continue watching"), onRemove)
    }

    @ViewBuilder private var menuItems: some View {
        Button(tr("Remove from Continue watching"), systemImage: "xmark.circle", action: onRemove)
        VideoMenuItems(item: item, actions: actions)
    }
}
