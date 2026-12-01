import StowKit
import SwiftUI

/// Search, as in the YouTube app: as you type it suggests your recent searches and matching videos
/// you already have; Search on the keyboard looks through all of YouTube (with yt-dlp, on the phone).
/// The results have YouTube's filters as chips (upload date, length, sort); a new search clears them.
struct SearchScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @State private var text = ""
    @State private var searchFocused = false
    /// The keyboard came up by itself once.
    @State private var autoFocused = false
    @State private var search = SearchModel()

    var body: some View {
        let query = text.trimmingCharacters(in: .whitespacesAndNewlines)
        List {
            if let submitted = search.submitted, query == submitted {
                results(for: submitted)
            } else if query.isEmpty {
                recents
            } else {
                suggestions(for: query)
            }
        }
        .listStyle(.plain)
        .prefetchesStreams()
        // The results (or the error) fade in over the placeholders.
        .animation(Motion.fade, value: search.loading)
        .scrollContentBackground(.hidden)
        .background(colors.background)
        .environment(\.defaultMinListRowHeight, 0)
        .scrollDismissesKeyboard(.immediately)
        .navigationTitle("Search")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $text, isPresented: $searchFocused, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search YouTube")
        .autocorrectionDisabled()
        .textInputAutocapitalization(.never)
        .onSubmit(of: .search) { run(text) }
        .task {
            if let query = LaunchRoutes.takeSearch() {
                run(query)
                return
            }
            // Straight to typing, as on YouTube (once the push has finished). Only the first time:
            // back from a video or channel opened from here, the keyboard stays down.
            guard search.submitted == nil, !autoFocused else { return }
            try? await Task.sleep(for: .milliseconds(450))
            // Left (or covered) before then.
            guard !Task.isCancelled else { return }
            autoFocused = true
            searchFocused = true
        }
    }

    private func run(_ text: String) {
        let q = text.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\n", with: " ")
        guard !q.isEmpty else { return }
        self.text = q
        hideKeyboard()
        search.run(q, repository: repository)
    }

    private func hideKeyboard() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    // MARK: - Results

    @ViewBuilder private func results(for submitted: String) -> some View {
        SearchFilterChips(filters: search.filters) { search.filter($0, repository: repository) }
            .plainListRow()
        if search.loading {
            ForEach(0..<3, id: \.self) { index in
                PlaceholderVideo(card: true, label: index == 0 ? "Loading" : nil).plainListRow()
            }
        } else if let error = search.error {
            LoadErrorView(title: "Couldn't search YouTube.", message: error) { run(submitted) }
                .plainListRow()
        } else {
            let results = search.resultIds.compactMap(repository.item)
            if results.isEmpty {
                EmptyState(search.filters.isDefault ? "No videos found for “\(submitted)”."
                                                    : "No videos found for “\(submitted)” with these filters.").plainListRow()
            } else {
                let actions = shell.actions.playing { shell.play(results, start: $0) }
                ForEach(results) { VideoCard(item: $0, actions: actions).plainListRow() }
                EmptyState("Shorts and live streams are left out.").plainListRow()
            }
        }
    }

    // MARK: - Before searching

    @ViewBuilder private var recents: some View {
        let recent = repository.prefs.recentSearches
        if recent.isEmpty {
            EmptyState("Search all of YouTube. Shorts and live streams are left out.").plainListRow()
        } else {
            HStack {
                Text("Recent searches")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(colors.secondaryText)
                Spacer()
                Button("Clear") { withAnimation(Motion.standard) { repository.prefs.clearRecentSearches() } }
                    .font(.footnote.weight(.medium))
                    .buttonStyle(.borderless)
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 4)
            .plainListRow()
            ForEach(recent, id: \.self) { recentRow($0) }
        }
    }

    @ViewBuilder private func suggestions(for query: String) -> some View {
        SuggestionRow(text: query, history: false) { run(query) }
        ForEach(SearchSuggestions.pastSearches(repository.prefs.recentSearches, matching: query), id: \.self) { recentRow($0) }
        let yours = SearchSuggestions.yourVideos(repository.everything, matching: query)
        if !yours.isEmpty {
            Text("Your videos")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(colors.secondaryText)
                .padding(.horizontal, 16)
                .padding(.top, 16)
                .padding(.bottom, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
                .plainListRow()
            ForEach(yours) { VideoRow(item: $0, actions: shell.actions).plainListRow() }
        }
    }

    private func recentRow(_ recent: String) -> some View {
        SuggestionRow(text: recent, history: true, onRemove: {
            withAnimation(Motion.standard) { repository.prefs.removeRecentSearch(recent) }
        }) { run(recent) }
            .swipeActions {
                Button("Remove", systemImage: "trash", role: .destructive) { repository.prefs.removeRecentSearch(recent) }
            }
    }
}

/// What to suggest while typing: every word typed must appear (in any order, any case).
enum SearchSuggestions {
    /// Up to five earlier searches, not the one typed exactly.
    static func pastSearches(_ recent: [String], matching query: String) -> [String] {
        let words = words(query)
        return Array(recent.filter { r in
            r.caseInsensitiveCompare(query) != .orderedSame && words.allSatisfy { r.lowercased().contains($0) }
        }.prefix(5))
    }

    /// Videos you already have (by title or channel).
    static func yourVideos(_ items: [VideoItem], matching query: String) -> [VideoItem] {
        let words = words(query)
        guard !words.isEmpty else { return [] }
        return items.filter { item in
            let haystack = (item.video.title + " " + item.video.channelTitle).lowercased()
            return words.allSatisfy { haystack.contains($0) }
        }
    }

    private static func words(_ query: String) -> [String] {
        query.lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
    }
}

/// One YouTube search at a time: a new one (or Try again) cancels the one under way.
@MainActor
@Observable
final class SearchModel {
    private(set) var submitted: String?
    private(set) var resultIds: [String] = []
    private(set) var loading = false
    private(set) var error: String?
    /// The filter chips' choices, for this search only.
    private(set) var filters = SearchFilters()
    @ObservationIgnored private var task: Task<Void, Never>?

    /// A new search, without filters.
    func run(_ query: String, filters: SearchFilters = SearchFilters(), repository: Repository) {
        task?.cancel()
        submitted = query
        self.filters = filters
        resultIds = []
        error = nil
        loading = true
        task = Task { [weak self] in
            do {
                let ids = try await repository.searchYouTube(query, filters: filters)
                guard !Task.isCancelled else { return }
                self?.resultIds = ids
            } catch {
                // A newer search replaced this one: it's still loading.
                guard !Task.isCancelled, !(error is CancellationError) else { return }
                self?.error = ErrorText.short(error)
            }
            self?.loading = false
        }
    }

    /// A chip changed: the same search again, with the new filters.
    func filter(_ filters: SearchFilters, repository: Repository) {
        guard let submitted, filters != self.filters else { return }
        run(submitted, filters: filters, repository: repository)
    }
}

/// YouTube's search filters as a row of chips, each opening its choices; a chip with a choice
/// other than the default is filled and says what's picked.
private struct SearchFilterChips: View {
    let filters: SearchFilters
    let onChange: (SearchFilters) -> Void

    var body: some View {
        ChipRow {
            FilterMenuChip(title: "Upload date", options: SearchFilters.UploadDate.allCases, selection: filters.uploadDate,
                           defaultValue: .any, label: \.label) { pick in
                var changed = filters
                changed.uploadDate = pick
                onChange(changed)
            }
            FilterMenuChip(title: "Length", options: SearchFilters.Length.listed, selection: filters.length,
                           defaultValue: .any, label: \.label) { pick in
                var changed = filters
                changed.length = pick
                onChange(changed)
            }
            FilterMenuChip(title: "Sort by", options: SearchFilters.Sort.allCases, selection: filters.sort,
                           defaultValue: .relevance, label: \.label, chosenLabel: { "Sort: \($0.label)" }) { pick in
                var changed = filters
                changed.sort = pick
                onChange(changed)
            }
        }
        .padding(.top, 4)
    }
}

/// A chip that opens a menu of choices (the one picked is checked).
private struct FilterMenuChip<Value: Hashable>: View {
    let title: String
    let options: [Value]
    let selection: Value
    let defaultValue: Value
    let label: (Value) -> String
    var chosenLabel: ((Value) -> String)?
    let onPick: (Value) -> Void
    @Environment(\.stowColors) private var colors

    var body: some View {
        let chosen = selection != defaultValue
        Menu {
            Picker(title, selection: Binding(get: { selection }, set: { onPick($0) })) {
                ForEach(options, id: \.self) { Text(label($0)).tag($0) }
            }
        } label: {
            HStack(spacing: 4) {
                Text(chosen ? (chosenLabel ?? label)(selection) : title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption.weight(.bold))
            }
            .foregroundStyle(chosen ? colors.chipSelectedText : colors.text)
            .padding(.horizontal, 14)
            .frame(minHeight: 36)
            .background(chosen ? colors.chipSelected : colors.chip, in: Capsule())
            .animation(Motion.quick, value: chosen)
            .contentShape(Capsule())
        }
        .accessibilityLabel(title)
        .accessibilityValue(label(selection))
    }
}

/// A search suggestion: a past search (a clock, removable) or "search for what you typed".
private struct SuggestionRow: View {
    let text: String
    let history: Bool
    var onRemove: (() -> Void)?
    let action: () -> Void
    @Environment(\.stowColors) private var colors

    var body: some View {
        HStack(spacing: 16) {
            Button(action: action) {
                HStack(spacing: 16) {
                    Image(systemName: history ? "clock.arrow.circlepath" : "magnifyingglass")
                        .font(.body)
                        .foregroundStyle(colors.secondaryText)
                        .frame(width: 24)
                    Text(text)
                        .font(.body)
                        .foregroundStyle(colors.text)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(minHeight: 52)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(history ? text : "Search for \(text)")
            if let onRemove {
                Button(action: onRemove) {
                    Image(systemName: "xmark")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.secondaryText)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("Remove “\(text)”")
            } else {
                Color.clear.frame(width: 44, height: 44)
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 4)
        .plainListRow()
    }
}
