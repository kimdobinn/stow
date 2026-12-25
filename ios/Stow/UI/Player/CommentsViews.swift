import StowKit
import SwiftUI

/// YouTube's comments teaser under the watch page's actions: the count and the top comment; tap
/// for all of them in a sheet. Saved comments show at once (downloaded videos keep theirs).
struct CommentsCard: View {
    let video: Video
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(PlaybackController.self) private var playback
    @Environment(\.stowColors) private var colors
    @State private var state: LoadState = .loading
    /// The video has started (or a few seconds went by): the lookup and the first seconds of the
    /// stream go before the comments, which would compete with them for Python and the network.
    @State private var started = false
    @State private var attempt = 0
    @State private var open = false

    enum LoadState: Equatable {
        case loading
        case loaded(CommentsPage)
        case failed
    }

    var body: some View {
        Button(action: tapped) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    Text(tr("Comments")).font(.subheadline.weight(.semibold)).foregroundStyle(colors.text)
                    if case .loaded(let page) = state, let count = page.shownCount {
                        Text(Format.shortCount(count)).font(.subheadline).foregroundStyle(colors.secondaryText)
                    }
                }
                switch state {
                case .loading:
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.mini)
                        Text(tr("Loading comments…")).font(.footnote).foregroundStyle(colors.secondaryText)
                    }
                case .failed:
                    Text(tr("Couldn't load the comments. Tap to try again.")).font(.footnote).foregroundStyle(colors.secondaryText)
                case .loaded(let page):
                    if let top = page.threads.first {
                        HStack(spacing: 10) {
                            ChannelAvatar(url: top.authorThumbnail, name: top.author.trimmingPrefix("@").description, size: 24)
                            Text(top.text)
                                .font(.footnote)
                                .foregroundStyle(colors.text)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                        }
                    } else {
                        Text(tr("No comments yet, or they're turned off.")).font(.footnote).foregroundStyle(colors.secondaryText)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(colors.chip, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .task(id: video.id) {
            if !playback.isStreaming || playback.hasFirstFrame || playback.error != nil { started = true; return }
            try? await Task.sleep(for: .seconds(5))
            if !Task.isCancelled { started = true }
        }
        // Started, or the comments opened before then: load them now.
        .onChange(of: playback.hasFirstFrame || playback.error != nil || open) { _, now in if now { started = true } }
        .task(id: "\(video.id)/\(attempt)/\(started)") {
            guard started || attempt > 0 else { return }
            state = .loading
            do {
                let page = try await repository.comments(video, fresh: attempt > 0)
                // The top comment fades in and the card grows, moving Up next down with it.
                withAnimation(Motion.fade) { state = .loaded(page) }
            } catch is CancellationError {
            } catch {
                withAnimation(Motion.fade) { state = .failed }
            }
        }
        .sheet(isPresented: $open) {
            if case .loaded(let page) = state {
                CommentsSheet(page: page, onRefresh: { attempt += 1 }, onOpenChannel: { id in
                    // The sheet goes and the player shrinks to the mini player, then the channel opens.
                    open = false
                    shell.openChannel(id)
                }).sheetTheme(repository)
            }
        }
    }

    private func tapped() {
        switch state {
        case .loaded(let page): if !page.threads.isEmpty { open = true }
        case .failed: attempt += 1
        case .loading: break
        }
    }
}

/// Every comment fetched, in YouTube's "Top" order, with their replies folded.
struct CommentsSheet: View {
    let page: CommentsPage
    let onRefresh: () -> Void
    let onOpenChannel: (String) -> Void
    @Environment(\.stowColors) private var colors
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(page.threads) { thread in
                CommentThread(thread: thread, onOpenChannel: onOpenChannel)
                    .listRowBackground(colors.raised)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 9, leading: 16, bottom: 9, trailing: 16))
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .background(colors.raised)
            .navigationTitle(tr("Comments"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Text(page.shownCount.map { Format.shortCount($0) } ?? tr("Top"))
                        .font(.subheadline)
                        .foregroundStyle(colors.secondaryText)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(tr("Refresh")) {
                        onRefresh()
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(colors.raised)
    }
}

private struct CommentThread: View {
    let thread: Comment
    let onOpenChannel: (String) -> Void
    @State private var showReplies = false
    @Environment(\.stowColors) private var colors

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            CommentRow(comment: thread, avatar: 32, onOpenChannel: onOpenChannel)
            if !thread.replies.isEmpty {
                Button {
                    withAnimation(Motion.brisk) { showReplies.toggle() }
                } label: {
                    HStack(spacing: 4) {
                        // One chevron that turns over, rather than two swapping.
                        Image(systemName: "chevron.down").font(.caption.weight(.bold))
                            .rotationEffect(.degrees(showReplies ? 180 : 0))
                        Text(thread.replies.count == 1 ? tr("1 reply") : tr("%@ replies", thread.replies.count))
                            .font(.footnote.weight(.semibold))
                    }
                    .foregroundStyle(colors.accent)
                    .padding(.vertical, 6)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.leading, 42)
                .padding(.top, 4)
                if showReplies {
                    VStack(alignment: .leading, spacing: 14) {
                        ForEach(thread.replies) { CommentRow(comment: $0, avatar: 24, onOpenChannel: onOpenChannel) }
                    }
                    .padding(.leading, 42)
                    .padding(.top, 8)
                    .transition(.opacity.combined(with: .offset(y: -6)))
                }
            }
        }
    }
}

private struct CommentRow: View {
    let comment: Comment
    let avatar: CGFloat
    let onOpenChannel: (String) -> Void
    @State private var showAll = false
    @Environment(\.stowColors) private var colors

    @Environment(Repository.self) private var repository

    private func openChannel() {
        guard let id = comment.authorId else { return }
        repository.rememberChannel(id, title: comment.author, avatarURL: comment.authorThumbnail)
        onOpenChannel(id)
    }

    private var isLong: Bool {
        comment.text.count > 300 || comment.text.filter { $0 == "\n" }.count >= 5
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            // Their picture and name go to their channel, as on YouTube.
            ChannelAvatar(url: comment.authorThumbnail, name: comment.author.trimmingPrefix("@").description, size: avatar)
                .contentShape(Circle())
                .onTapGesture { openChannel() }
                .accessibilityAddTraits(comment.authorId == nil ? [] : .isButton)
                .accessibilityHint(comment.authorId == nil ? "" : tr("Goes to their channel"))
            VStack(alignment: .leading, spacing: 2) {
                if comment.isPinned {
                    Label(tr("Pinned"), systemImage: "pin")
                        .font(.caption2)
                        .foregroundStyle(colors.secondaryText)
                }
                HStack(spacing: 0) {
                    Text(comment.author)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(colors.text)
                        .padding(.horizontal, comment.byUploader ? 6 : 0)
                        .background(comment.byUploader ? colors.chip : .clear, in: Capsule())
                        .onTapGesture { openChannel() }
                    if let posted = comment.postedAt {
                        Text("  ·  " + Format.ago(posted))
                            .font(.caption)
                            .foregroundStyle(colors.secondaryText)
                    }
                }
                .lineLimit(1)
                Text(comment.text)
                    .font(.subheadline)
                    .foregroundStyle(colors.text)
                    .lineLimit(isLong && !showAll ? 5 : nil)
                    .textSelection(.enabled)
                if isLong {
                    Button(showAll ? tr("Show less") : tr("Read more")) { withAnimation(Motion.brisk) { showAll.toggle() } }
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.secondaryText)
                        .buttonStyle(.plain)
                        .padding(.vertical, 3)
                }
                HStack(spacing: 5) {
                    Image(systemName: "hand.thumbsup").accessibilityLabel(tr("Likes"))
                    if comment.likes > 0 { Text(Format.shortCount(comment.likes)) }
                    if comment.isHearted {
                        Image(systemName: "heart.fill")
                            .foregroundStyle(Color(hex: 0xFF3B30))
                            .padding(.leading, 8)
                            .accessibilityLabel(tr("Hearted by the channel"))
                    }
                }
                .font(.caption)
                .foregroundStyle(colors.secondaryText)
                .padding(.top, 4)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
