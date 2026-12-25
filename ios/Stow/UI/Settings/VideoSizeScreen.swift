import StowKit
import SwiftUI

/// What a feed looks like at a video size, as numbers: the screen and its bars in points, and how
/// that fits a preview `width` wide (pure, so it's tested). The preview shows Home at its top:
/// the bars with the large title, the chips, then the videos down to the tab bar.
nonisolated struct FeedPreviewRules: Equatable, Sendable {
    /// The whole screen.
    var screen: CGSize
    /// What the bars cover at the top (the status bar and the navigation bar) and at the end (the tab bar).
    var barsTop: CGFloat
    var barsBottom: CGFloat
    var width: CGFloat = 150

    /// The large title under the navigation bar, and the row of chips under that.
    static let largeTitle: CGFloat = 52
    static let chips: CGFloat = 52

    /// Preview points per screen point.
    var scale: CGFloat { screen.width > 0 ? width / screen.width : 0 }
    var height: CGFloat { screen.height * scale }
    /// Where the videos start on the real screen.
    var top: CGFloat { barsTop + Self.largeTitle + Self.chips }

    func rowHeight(_ size: VideoSize) -> CGFloat { FeedLayout.rowHeight(size, width: screen.width) }

    /// How many videos fit between the chips and the tab bar (2.4: two and part of a third).
    func videosShowing(_ size: VideoSize) -> Double {
        let room = screen.height - top - barsBottom
        let row = rowHeight(size)
        guard room > 0, row > 0 else { return 0 }
        return Double(room / row) * Double(size.columns)
    }

    /// Rows to draw: down to the screen's end, under the tab bar, as the real list runs.
    func rows(_ size: VideoSize) -> Int {
        let row = rowHeight(size)
        guard row > 0, screen.height > top else { return 0 }
        return Int(((screen.height - top) / row).rounded(.up))
    }
}

/// Settings › Video size: a small screen showing the feed at the size picked, and the three sizes.
struct VideoSizeScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors
    @Environment(\.calm) private var calm
    /// This screen's size and bars, for the preview's proportions (an iPhone 17 Pro's until measured).
    @State private var rules = FeedPreviewRules(screen: CGSize(width: 402, height: 874), barsTop: 116, barsBottom: 83)

    var body: some View {
        let prefs = repository.prefs
        List {
            Section {
                FeedPreview(size: prefs.videoSize, rules: rules, thumbnails: calm ? [] : thumbnails)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 4)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                    .accessibilityElement()
                    .accessibilityLabel(tr("Preview: %@", prefs.videoSize.detail))
            }
            Section {
                ForEach(VideoSize.allCases) { size in
                    Button {
                        withAnimation(Motion.screen) { prefs.videoSize = size }
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(size == .large ? tr("Large (default)") : size.label)
                                    .foregroundStyle(colors.text)
                                Text(size.detail)
                                    .font(.footnote)
                                    .foregroundStyle(colors.secondaryText)
                            }
                            Spacer()
                            if prefs.videoSize == size {
                                Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundStyle(colors.accent)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(prefs.videoSize == size ? .isSelected : [])
                }
            } footer: {
                Text(tr("How big videos are in Home, Subscriptions and search results. Smaller fits more on a screen."))
            }
            .listRowBackground(colors.raised)
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(tr("Video size"))
        .navigationBarTitleDisplayMode(.inline)
        .onGeometryChange(for: FeedPreviewRules.self) { proxy in
            let insets = proxy.safeAreaInsets
            let frame = proxy.frame(in: .global)
            // The list runs under the bars; if its frame stopped at them, they're added back.
            let under = frame.minY <= 1
            return FeedPreviewRules(screen: CGSize(width: frame.width, height: frame.height + (under ? 0 : insets.top + insets.bottom)),
                                    barsTop: insets.top, barsBottom: insets.bottom)
        } action: { measured in
            if measured.screen.width > 0, measured.screen.height > 0 { rules = measured }
        }
    }

    /// The pictures of the first videos in your feed, so the preview shows your own.
    private var thumbnails: [String] {
        let feed = repository.recommended.isEmpty ? repository.subscriptionsFeed : repository.recommended
        return feed.prefix(16).compactMap(\.video.thumbnailURL)
    }
}

/// A phone's screen in small: the title, the chips, the feed at `size` and the tab bar, in the
/// theme's colours. Pictures are the feed's own (grey past the last, or without any); text is bars.
struct FeedPreview: View {
    let size: VideoSize
    let rules: FeedPreviewRules
    let thumbnails: [String]
    @Environment(\.stowColors) private var colors

    private var scale: CGFloat { rules.scale }

    var body: some View {
        VStack(spacing: 0) {
            header
            // One size fades into the next.
            ZStack(alignment: .top) {
                feed.id(size).transition(.opacity)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .frame(width: rules.width, height: rules.height, alignment: .top)
        .background(colors.background)
        .overlay(alignment: .bottom) { tabBar }
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(colors.divider, lineWidth: 1) }
        .shadow(color: .black.opacity(0.08), radius: 8, y: 2)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 0) {
            // The navigation bar's two round buttons.
            HStack(spacing: 4 * scale * 2) {
                Spacer()
                Circle().fill(colors.chip).frame(width: 34 * scale, height: 34 * scale)
                Circle().fill(colors.chip).frame(width: 34 * scale, height: 34 * scale)
            }
            .frame(height: rules.barsTop * scale, alignment: .bottom)
            RoundedRectangle(cornerRadius: 3).fill(colors.text)
                .frame(width: 96 * scale, height: 24 * scale)
                .frame(height: FeedPreviewRules.largeTitle * scale)
            HStack(spacing: 8 * scale) {
                Capsule().fill(colors.chipSelected).frame(width: 44 * scale, height: 32 * scale)
                Capsule().fill(colors.chip).frame(width: 110 * scale, height: 32 * scale)
            }
            .frame(height: FeedPreviewRules.chips * scale)
        }
        .padding(.horizontal, FeedLayout.margin * scale)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var feed: some View {
        let picture = FeedLayout.thumbnail(size, width: rules.screen.width)
        let width = picture.width * scale, height = picture.height * scale
        return VStack(spacing: 0) {
            ForEach(0..<rules.rows(size), id: \.self) { row in
                Group {
                    switch size {
                    case .large:
                        VStack(alignment: .leading, spacing: 12 * scale) {
                            thumbnail(row, corner: 14).frame(width: width, height: height)
                            HStack(alignment: .top, spacing: 12 * scale) {
                                Circle().fill(colors.chip).frame(width: 36 * scale, height: 36 * scale)
                                lines(title: 16, meta: 13, width: width - 100 * scale)
                            }
                        }
                        .padding(.top, 8 * scale)
                    case .medium:
                        HStack(alignment: .top, spacing: FeedLayout.gap * scale) {
                            ForEach(0..<2, id: \.self) { column in
                                VStack(alignment: .leading, spacing: 8 * scale) {
                                    thumbnail(row * 2 + column, corner: 10).frame(width: width, height: height)
                                    lines(title: 15, meta: 12, width: width - 30 * scale)
                                }
                            }
                        }
                        .padding(.top, 8 * scale)
                    case .small:
                        HStack(alignment: .top, spacing: 12 * scale) {
                            thumbnail(row, corner: 10).frame(width: width, height: height)
                            lines(title: 15, meta: 13, width: (rules.screen.width - FeedLayout.rowThumbnailWidth - 80) * scale)
                        }
                        .padding(.top, 8 * scale)
                    }
                }
                .padding(.horizontal, FeedLayout.margin * scale)
                .frame(maxWidth: .infinity, alignment: .topLeading)
                .frame(height: rules.rowHeight(size) * scale, alignment: .top)
            }
        }
    }

    /// The feed's picture for the video at `index`, or a grey block.
    private func thumbnail(_ index: Int, corner: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: corner * scale, style: .continuous)
            .fill(colors.chip)
            .overlay { if thumbnails.indices.contains(index) { RemoteImage(thumbnails[index], maxPixels: 360) } }
            .clipShape(RoundedRectangle(cornerRadius: corner * scale, style: .continuous))
    }

    /// A two-line title and the line under it, as bars as tall as text of those sizes.
    private func lines(title: CGFloat, meta: CGFloat, width: CGFloat) -> some View {
        let wide = max(0, width)
        return VStack(alignment: .leading, spacing: 5 * scale) {
            RoundedRectangle(cornerRadius: 2).fill(colors.secondaryText.opacity(0.7)).frame(width: wide, height: title * 0.7 * scale)
            RoundedRectangle(cornerRadius: 2).fill(colors.secondaryText.opacity(0.7)).frame(width: wide * 0.6, height: title * 0.7 * scale)
            RoundedRectangle(cornerRadius: 2).fill(colors.secondaryText.opacity(0.35)).frame(width: wide * 0.75, height: meta * 0.7 * scale)
        }
    }

    /// The floating tab bar, the first tab lit.
    private var tabBar: some View {
        HStack(spacing: 0) {
            ForEach(0..<4, id: \.self) { tab in
                Circle().fill(tab == 0 ? colors.accent : colors.secondaryText.opacity(0.5))
                    .frame(width: 20 * scale, height: 20 * scale)
                    .frame(maxWidth: .infinity)
            }
        }
        .frame(height: 54 * scale)
        .background(colors.raised, in: Capsule())
        .overlay { Capsule().strokeBorder(colors.divider.opacity(0.6), lineWidth: 0.5) }
        .shadow(color: .black.opacity(0.15), radius: 3, y: 1)
        .padding(.horizontal, 22 * scale)
        .padding(.bottom, max(8, rules.barsBottom - 58) * scale)
    }
}
