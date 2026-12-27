import StowKit
import SwiftUI
import UIKit

/// A one-line hint on Home that a new version is out; tap for the update sheet, or close it
/// (it stays closed for that version; Settings › About still offers the update).
struct UpdateBanner: View {
    @Environment(UpdateChecker.self) private var updates
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors

    var body: some View {
        if updates.showsBanner, let update = updates.available {
            HStack(spacing: 10) {
                Button {
                    shell.update = update
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "arrow.down.circle.fill")
                            .font(.title3)
                            .foregroundStyle(colors.accent)
                            .accessibilityHidden(true)
                        Text(tr("Stow %@ is out", update.version))
                            .foregroundStyle(colors.text)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Text(tr("See what's new"))
                            .fontWeight(.semibold)
                            .foregroundStyle(colors.accent)
                            .lineLimit(1)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                Button {
                    withAnimation(Motion.standard) { updates.dismissBanner() }
                } label: {
                    Image(systemName: "xmark")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.secondaryText)
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tr("Hide"))
            }
            .font(.subheadline)
            .padding(.leading, 12)
            .padding(.trailing, 6)
            .padding(.vertical, 8)
            .background(colors.chip, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .padding(.horizontal, 16)
            .padding(.top, 4)
            .padding(.bottom, 8)
            .motionTransition(.opacity.combined(with: .move(edge: .top)))
        }
    }
}

/// A new version's notes, with "Update in SideStore" (its install link, which asks before it
/// installs) or AltStore's, or the release page when neither is on the phone.
struct UpdateSheet: View {
    let update: AppUpdate
    @Environment(UpdateChecker.self) private var updates
    @Environment(\.stowColors) private var colors
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    /// The steps are open: by a tap, or from the start when this version was tried and isn't installed.
    @State private var showsSteps: Bool?

    var body: some View {
        let link = Updates.link(for: update) { UIApplication.shared.canOpenURL($0) }
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 14) {
                StowMark(size: 52)
                VStack(alignment: .leading, spacing: 2) {
                    Text(tr("Stow %@", update.version))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(colors.text)
                    Text(subtitle)
                        .font(.subheadline)
                        .foregroundStyle(colors.secondaryText)
                }
            }
            .padding(.bottom, 18)

            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    // Tried and still here: how to get it installed comes before what's in it.
                    if triedBefore { steps(for: link.installer) }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(tr("What's new"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(colors.secondaryText)
                        Text(notes)
                            .font(.body)
                            .foregroundStyle(colors.text)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .textSelection(.enabled)
                    }
                    if !triedBefore { steps(for: link.installer) }
                }
            }
            .scrollBounceBehavior(.basedOnSize)

            Text(hint(link.installer))
                .font(.footnote)
                .foregroundStyle(colors.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 14)

            HStack(spacing: 12) {
                Button {
                    updates.dismissBanner()
                    dismiss()
                } label: {
                    Text(tr("Not now")).frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                Button {
                    if link.installer != .browser { updates.tried(update) }
                    dismiss()
                    openURL(link.url)
                } label: {
                    Text(buttonTitle(link.installer)).fontWeight(.semibold).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
            }
            .controlSize(.large)
            .buttonBorderShape(.capsule)
            .padding(.top, 14)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .tint(colors.accent)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(colors.raised)
    }

    private var triedBefore: Bool { updates.triedVersion == update.version }

    /// What SideStore or AltStore needs to install it, under a line to tap.
    @ViewBuilder private func steps(for installer: Updates.Installer) -> some View {
        let steps = Updates.steps(for: installer)
        if !steps.isEmpty {
            let open = showsSteps ?? triedBefore
            VStack(alignment: .leading, spacing: 10) {
                Button {
                    withAnimation(Motion.standard) { showsSteps = !open }
                } label: {
                    HStack {
                        Text(triedBefore ? tr("Didn't it install?") : tr("Before you update"))
                            .fontWeight(.semibold)
                        Spacer(minLength: 8)
                        Image(systemName: "chevron.down")
                            .font(.footnote.weight(.semibold))
                            .rotationEffect(.degrees(open ? 180 : 0))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(colors.accent)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint(open ? tr("Hide") : tr("Show"))
                if open {
                    ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                        HStack(alignment: .firstTextBaseline, spacing: 10) {
                            Text(verbatim: "\(index + 1)")
                                .fontWeight(.semibold)
                                .foregroundStyle(colors.accent)
                            Text(step)
                                .foregroundStyle(colors.text)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
            }
            .font(.subheadline)
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(colors.chip, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    /// "You have 0.1.0 · released 2 days ago".
    private var subtitle: String {
        var parts = [tr("You have %@", updates.currentVersion)]
        if let date = update.publishedAt {
            let seconds = Date.now.timeIntervalSince(date)
            if seconds >= 0, seconds < 7 * 86_400 {
                // "2 hours ago", "yesterday"
                let ago = Format.ago(date)
                parts.append(tr("released %@", ago.prefix(1).lowercased() + ago.dropFirst()))
            } else {
                parts.append(tr("released %@", date.formatted(.dateTime.month(.abbreviated).day().locale(AppLanguage.shared.locale))))
            }
        }
        return parts.joined(separator: " · ")
    }

    /// GitHub's Markdown: inline styles and links, lines as written, list items as bullets.
    private var notes: AttributedString {
        var text = update.notes.isEmpty ? tr("No notes for this version.") : update.notes
        // Markdown's "- item" lines as bullets.
        text = text.split(separator: "\n", omittingEmptySubsequences: false).map { line in
            line.hasPrefix("- ") || line.hasPrefix("* ") ? "• " + line.dropFirst(2) : String(line)
        }.joined(separator: "\n")
        let options = AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        return (try? AttributedString(markdown: text, options: options)) ?? AttributedString(text)
    }

    private func buttonTitle(_ installer: Updates.Installer) -> String {
        switch installer {
        case .sideStore: tr("Update in SideStore")
        case .altStore: tr("Update in AltStore")
        case .browser: tr("Open on GitHub")
        }
    }

    private func hint(_ installer: Updates.Installer) -> String {
        switch installer {
        case .sideStore: tr("SideStore asks before it installs. It can also update Stow from its own Updates list.")
        case .altStore: tr("AltStore asks before it installs. It can also update Stow from its own Updates list.")
        case .browser where update.ipaURL == nil: tr("This release has no app file, so this opens it on GitHub.")
        case .browser: tr("SideStore isn't on this phone, so this opens the release on GitHub.")
        }
    }
}
