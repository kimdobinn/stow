import StowKit
import SwiftUI

/// Settings › Video titles: as the channel wrote them, or its English ones.
struct VideoTitlesScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(\.stowColors) private var colors

    var body: some View {
        let prefs = repository.prefs
        List {
            ForEach(TitleLanguage.allCases) { language in
                Button {
                    prefs.titleLanguage = language
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(language.label)
                                .foregroundStyle(colors.text)
                            Text(language.detail)
                                .font(.footnote)
                                .foregroundStyle(colors.secondaryText)
                        }
                        Spacer()
                        if prefs.titleLanguage == language {
                            Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundStyle(colors.accent)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(prefs.titleLanguage == language ? .isSelected : [])
            }
            .listRowBackground(colors.raised)
        }
        .scrollContentBackground(.hidden)
        .background(colors.groupedBackground)
        .navigationTitle(tr("Video titles"))
        .navigationBarTitleDisplayMode(.inline)
    }
}
