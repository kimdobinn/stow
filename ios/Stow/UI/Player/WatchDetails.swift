import StowKit
import SwiftUI

/// The line under the watch page's title, as on YouTube: "1.2M views · 3 years ago". The
/// upload date from the details when known (exact), else the listing's rough one.
enum WatchLine {
    static func line(_ item: VideoItem, details: VideoDetails?, length: Int, now: Date = .now) -> String {
        [(details?.viewCount ?? item.video.viewCount).map(Format.views) ?? "", when(item, details: details, now: now),
         length > 0 ? Format.duration(ms: length) : "", item.video.isMembersOnly ? tr("Members only") : ""]
            .filter { !$0.isEmpty }.joined(separator: " · ")
    }

    static func when(_ item: VideoItem, details: VideoDetails?, now: Date = .now) -> String {
        guard let uploaded = details?.uploadedAt else { return Format.whenText(item, now: now) }
        var dated = item
        dated.video.publishedAt = uploaded
        return Format.whenText(dated, now: now)
    }
}

/// YouTube's description box under the actions: a few lines, tap for all of it with the likes,
/// views and date. Expanded, links open and timestamps ("1:23") jump the video there.
struct DescriptionCard: View {
    let item: VideoItem
    let details: VideoDetails
    let onSeek: (Double) -> Void
    @Environment(\.stowColors) private var colors
    @State private var expanded = false

    static let collapsedLines = 3

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if expanded {
                stats
                if let description = details.description, !description.isEmpty {
                    Text(Self.linked(description))
                        .font(.footnote)
                        .foregroundStyle(colors.text)
                        .tint(Color(hex: 0x3EA6FF))
                        .textSelection(.enabled)
                        .environment(\.openURL, OpenURLAction { url in
                            guard let seconds = Self.seekSeconds(url) else { return .systemAction }
                            onSeek(Double(seconds))
                            return .handled
                        })
                }
                Button(tr("Show less")) { withAnimation(Motion.standard) { expanded = false } }
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(colors.text)
                    .buttonStyle(.plain)
            } else {
                Button { withAnimation(Motion.standard) { expanded = true } } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(collapsedHeadline)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(colors.text)
                        if let description = details.description, !description.isEmpty {
                            Text(description)
                                .font(.footnote)
                                .foregroundStyle(colors.text)
                                .lineLimit(Self.collapsedLines)
                                .multilineTextAlignment(.leading)
                        }
                        Text(tr("…more"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(colors.text)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint(tr("Shows the whole description"))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(colors.chip, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        // Another video on the same page starts folded.
        .onChange(of: item.id) { _, _ in expanded = false }
    }

    private var collapsedHeadline: String {
        [details.viewCount.map(Format.views) ?? "", WatchLine.when(item, details: details)]
            .filter { !$0.isEmpty }.joined(separator: "  ")
    }

    /// Likes, views and the date in three columns, as YouTube opens its description.
    private var stats: some View {
        HStack(alignment: .top, spacing: 0) {
            if let likes = details.likeCount { column(Format.shortCount(likes), likes == 1 ? tr("Like") : tr("Likes")) }
            if let views = details.viewCount { column(Format.shortCount(views), views == 1 ? tr("View") : tr("Views")) }
            if let uploaded = details.uploadedAt {
                column(uploaded.formatted(.dateTime.month(.abbreviated).day().locale(AppLanguage.shared.locale)),
                       uploaded.formatted(.dateTime.year().locale(AppLanguage.shared.locale)))
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func column(_ value: String, _ label: String) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.headline).foregroundStyle(colors.text)
            Text(label).font(.caption).foregroundStyle(colors.secondaryText)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    // MARK: - Links and timestamps

    /// The scheme of a timestamp's link: handled here, never opened.
    static let seekScheme = "stow-seek"

    static func linked(_ description: String) -> AttributedString {
        var text = AttributedString()
        for run in DescriptionText.runs(description) {
            switch run {
            case .text(let plain):
                text += AttributedString(plain)
            case .link(let url, let written):
                var link = AttributedString(written)
                link.link = url
                text += link
            case .time(let seconds, let written):
                var time = AttributedString(written)
                time.link = URL(string: "\(seekScheme):\(seconds)")
                text += time
            }
        }
        return text
    }

    /// The seconds a timestamp's link jumps to; nil for a web link.
    static func seekSeconds(_ url: URL) -> Int? {
        guard url.scheme == seekScheme else { return nil }
        return Int(url.absoluteString.dropFirst(seekScheme.count + 1))
    }
}

/// The watch page's chapters: a row of cards (the storyboard's picture when there is one), the
/// one playing marked. Tap one to jump there.
struct ChaptersSection: View {
    let chapters: [Chapter]
    let controller: PlaybackController

    var body: some View {
        // Only the chapter playing: the cards redraw when it changes, not with every tick.
        ChapterCarousel(chapters: chapters, current: Chapter.index(in: chapters, at: controller.position),
                        storyboard: controller.details?.storyboard, controller: controller)
            .equatable()
    }
}

private struct ChapterCarousel: View, Equatable {
    let chapters: [Chapter]
    let current: Int?
    /// Whose pictures the cards show (fresh details may bring new sheet links).
    let storyboard: Storyboard?
    let controller: PlaybackController
    @Environment(\.stowColors) private var colors
    /// The card at the row's leading edge. Set once, to the chapter playing, when the row first
    /// shows: a `ScrollViewReader` would scroll the watch page too, each time the lazy page
    /// brought the row back on screen.
    @State private var leading: Chapter.ID?

    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.chapters == b.chapters && a.current == b.current && a.storyboard == b.storyboard && a.controller === b.controller
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(tr("Chapters"))
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 10) {
                    ForEach(Array(chapters.enumerated()), id: \.element.id) { index, chapter in
                        Button { controller.seek(to: chapter.start) } label: {
                            card(chapter, playing: index == current)
                        }
                        .buttonStyle(PressableStyle())
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, 16)
                .padding(.bottom, 6)
            }
            .scrollPosition(id: $leading, anchor: .leading)
            .onAppear { if leading == nil, let current, current > 0 { leading = chapters[current].id } }
        }
        // The highlight moves from one card to the next.
        .animation(Motion.quick, value: current)
    }

    private func card(_ chapter: Chapter, playing: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if let storyboard {
                ChapterPicture(frames: controller.storyboardFrames, storyboard: storyboard, seconds: chapter.start)
                    .frame(width: 144, height: 81)
                    .overlay(alignment: .bottomTrailing) {
                        Text(Format.duration(ms: Int(chapter.start * 1000)))
                            .font(.caption2.weight(.semibold).monospacedDigit())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 4)
                            .padding(.vertical, 1)
                            .background(.black.opacity(0.75), in: RoundedRectangle(cornerRadius: 4))
                            .padding(4)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            } else {
                Text(Format.duration(ms: Int(chapter.start * 1000)))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(playing ? colors.accent : colors.secondaryText)
            }
            Text(chapter.title.isEmpty ? tr("Chapter") : chapter.title)
                .font(.footnote.weight(.medium))
                .foregroundStyle(colors.text)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
                .frame(width: 144, alignment: .leading)
        }
        .padding(8)
        .background(playing ? colors.chip : .clear, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(playing ? colors.text.opacity(0.25) : colors.chip, lineWidth: 1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(chapter.title), \(Format.duration(ms: Int(chapter.start * 1000)))")
        .accessibilityAddTraits(playing ? .isSelected : [])
    }
}

/// All the chapters, from the chapter's name on the video: tap one to jump there.
struct ChapterList: View {
    let chapters: [Chapter]
    let controller: PlaybackController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.stowColors) private var colors

    var body: some View {
        let current = Chapter.index(in: chapters, at: controller.position)
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    ForEach(Array(chapters.enumerated()), id: \.element.id) { index, chapter in
                        Button {
                            controller.seek(to: chapter.start)
                            dismiss()
                        } label: {
                            row(chapter, playing: index == current)
                        }
                        .buttonStyle(.plain)
                        .listRowBackground(index == current ? colors.chip : colors.background)
                        .id(index)
                    }
                }
                .listStyle(.plain)
                .onAppear { if let current { proxy.scrollTo(current, anchor: .center) } }
            }
            .navigationTitle(tr("Chapters"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(tr("Done")) { dismiss() }
                }
            }
        }
    }

    private func row(_ chapter: Chapter, playing: Bool) -> some View {
        HStack(spacing: 12) {
            if let storyboard = controller.details?.storyboard {
                ChapterPicture(frames: controller.storyboardFrames, storyboard: storyboard, seconds: chapter.start)
                    .frame(width: 112, height: 63)
                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(chapter.title.isEmpty ? tr("Chapter") : chapter.title)
                    .font(.subheadline.weight(playing ? .semibold : .regular))
                    .foregroundStyle(colors.text)
                    .lineLimit(2)
                Text(Format.duration(ms: Int(chapter.start * 1000)))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(playing ? colors.accent : colors.secondaryText)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(playing ? .isSelected : [])
    }
}

/// A chapter's picture from the storyboard; dark until its sheet arrives.
private struct ChapterPicture: View {
    let frames: StoryboardFrames
    let storyboard: Storyboard
    let seconds: Double
    @State private var image: UIImage?

    var body: some View {
        Color.black
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill().transition(.opacity)
                }
            }
            .clipped()
            .task(id: "\(seconds)|\(storyboard.sheets.first?.absoluteString ?? "")") {
                // A moment in, so it's the chapter's own picture rather than the last frame before it.
                let found = await frames.frame(at: seconds + 1)
                withAnimation(Motion.fade) { image = found }
            }
    }
}
