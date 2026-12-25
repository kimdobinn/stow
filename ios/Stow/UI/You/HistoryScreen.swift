import StowKit
import SwiftUI

/// Everything you watched on this phone, the latest first, under "Today", "Yesterday", the
/// weekdays of this week, then dates. ⋯ › "Clear all history" forgets it all.
struct HistoryScreen: View {
    @Environment(Repository.self) private var repository
    @Environment(Shell.self) private var shell
    @Environment(\.stowColors) private var colors
    @State private var confirmClear = false

    var body: some View {
        let history = repository.history
        let days = HistoryDays.group(repository.watchHistory.entries, items: history)
        let actions = shell.historyActions(history)
        List {
            if history.isEmpty {
                EmptyState(tr("No history yet.")).plainListRow()
            }
            ForEach(days) { day in
                SectionHeader(day.title).plainListRow()
                ForEach(day.items) { item in
                    VideoRow(item: item, actions: actions)
                        .plainListRow()
                        .swipeActions {
                            Button(tr("Remove"), systemImage: "xmark.circle", role: .destructive) { actions.removeFromHistory?(item) }
                        }
                }
            }
        }
        .listStyle(.plain)
        // A video removed (or watched again) slides the rows into place instead of jumping.
        .animation(Motion.standard, value: history.map(\.id))
        .scrollContentBackground(.hidden)
        .background(colors.background)
        .environment(\.defaultMinListRowHeight, 0)
        .prefetchesStreams()
        .navigationTitle(tr("History"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !history.isEmpty {
                Menu(tr("More"), systemImage: "ellipsis") {
                    Button(tr("Clear all history"), systemImage: "trash", role: .destructive) { confirmClear = true }
                }
                .tint(colors.text)
            }
        }
        .confirmationDialog(tr("Clear all history?"), isPresented: $confirmClear, titleVisibility: .visible) {
            Button(tr("Clear all history"), role: .destructive) {
                withAnimation(Motion.standard) { repository.clearHistory() }
                shell.notify(tr("History cleared"))
            }
        } message: {
            Text(tr("Stow forgets what you watched on this phone. Downloads and where you left off stay."))
        }
    }
}

/// History's days: what you watched each day, the latest first, and what the day is called.
enum HistoryDays {
    struct Day: Identifiable, Equatable {
        /// The day's start.
        var id: Date
        var title: String
        var items: [VideoItem]
    }

    /// `entries` in their order, split by the day they were watched; `items` are the videos as
    /// listed (entries not among them, Shorts say, are left out).
    static func group(_ entries: [HistoryEntry], items: [VideoItem], now: Date = .now,
                      calendar: Calendar = .current, locale: Locale = AppLanguage.shared.locale) -> [Day] {
        let byId = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        var days: [Day] = []
        for entry in entries {
            guard let item = byId[entry.video.id] else { continue }
            let start = calendar.startOfDay(for: entry.watchedAt)
            if days.last?.id == start {
                days[days.count - 1].items.append(item)
            } else {
                days.append(Day(id: start, title: title(start, now: now, calendar: calendar, locale: locale), items: [item]))
            }
        }
        return days
    }

    /// "Today", "Yesterday", "Monday" (earlier this week), "Nov 3" (this year), "Nov 3, 2025".
    static func title(_ day: Date, now: Date = .now, calendar: Calendar = .current, locale: Locale = AppLanguage.shared.locale) -> String {
        if calendar.isDate(day, inSameDayAs: now) { return tr("Today") }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(day, inSameDayAs: yesterday) {
            return tr("Yesterday")
        }
        var style = Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone)
        if day < now, calendar.isDate(day, equalTo: now, toGranularity: .weekOfYear) {
            return day.formatted(style.weekday(.wide))
        }
        style = style.month(.abbreviated).day()
        if !calendar.isDate(day, equalTo: now, toGranularity: .year) { style = style.year() }
        return day.formatted(style)
    }
}

extension Shell {
    /// The app's actions on History: playing within it, and "Remove from history".
    func historyActions(_ history: [VideoItem]) -> VideoActions {
        var actions = self.actions.playing { [weak self] in self?.play(history, start: $0) }
        actions.removeFromHistory = { [weak self] item in
            withAnimation(Motion.standard) { self?.repository.removeFromHistory(item.id) }
            self?.notify(tr("Removed from history"))
        }
        return actions
    }
}
