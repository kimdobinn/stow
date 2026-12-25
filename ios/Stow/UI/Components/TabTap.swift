import SwiftUI
import UIKit

/// The tab you're on, tapped again at its first screen, as in the YouTube app: the list goes back
/// to the top, and a tap once it's there refreshes it (Home and Subscriptions; Downloads and You
/// only go up). Pure, so it's tested.
enum TabTapRules {
    enum Action: Equatable { case toTop, refresh, nothing }

    /// At rest at the top, the content sits a top inset below the view's edge (under the bars).
    static func isAtTop(offset: CGFloat, insetTop: CGFloat) -> Bool { offset <= 1 - insetTop }

    /// Pulled down past its resting place at the top.
    static func isPastTop(offset: CGFloat, insetTop: CGFloat) -> Bool { offset < -insetTop - 0.5 }

    /// `refreshes`: the list can be refreshed at all; `refreshing`: it is being, now.
    static func action(atTop: Bool, refreshes: Bool, refreshing: Bool) -> Action {
        if !atTop { return .toTop }
        return refreshes && !refreshing ? .refresh : .nothing
    }
}

/// Takes a scroll view to its top with the bars as they are there: under a large title the top
/// inset shrinks as the list scrolls and the title folds away, and scrolling back to the inset
/// of that moment would leave the title folded.
@MainActor
final class TopScroller {
    private(set) weak var scrollView: UIScrollView?
    private var observation: NSKeyValueObservation?
    /// The tallest the bars have been over this list at this width (a phone on its side has lower ones).
    private var restInset: CGFloat = 0
    private var width: CGFloat = 0

    func attach(_ scrollView: UIScrollView) {
        guard self.scrollView !== scrollView else { return }
        self.scrollView = scrollView
        restInset = 0
        observation = scrollView.observe(\.contentOffset) { [weak self] _, _ in
            MainActor.assumeIsolated { self?.note() }
        }
        note()
    }

    private func note() {
        guard let scrollView else { return }
        if scrollView.bounds.width != width {
            width = scrollView.bounds.width
            restInset = 0
        }
        restInset = max(restInset, scrollView.adjustedContentInset.top)
    }

    var isAtTop: Bool {
        guard let scrollView else { return true }
        return TabTapRules.isAtTop(offset: scrollView.contentOffset.y, insetTop: scrollView.adjustedContentInset.top)
    }

    func scrollToTop() {
        guard let scrollView else { return }
        note()
        scrollView.setContentOffset(CGPoint(x: 0, y: -restInset), animated: true)
        // If the bars didn't grow back that far, the list is left pulled down: let it rest.
        Task { @MainActor [weak scrollView] in
            try? await Task.sleep(for: .milliseconds(500))
            guard let scrollView, !scrollView.isTracking, !scrollView.isDecelerating else { return }
            let insetTop = scrollView.adjustedContentInset.top
            if TabTapRules.isPastTop(offset: scrollView.contentOffset.y, insetTop: insetTop) {
                scrollView.setContentOffset(CGPoint(x: 0, y: -insetTop), animated: true)
            }
        }
    }
}

extension View {
    /// `tab` tapped again while this is its screen takes the list to the top. Put it on the scroll
    /// view's content (in a List: on a row that shows when the list first does).
    func tabTapGoesToTop(_ tab: AppTab) -> some View {
        modifier(TabTapToTop(tab: tab))
    }
}

private struct TabTapToTop: ViewModifier {
    let tab: AppTab
    @Environment(Shell.self) private var shell
    @State private var top = TopScroller()

    func body(content: Content) -> some View {
        content
            .background(ScrollViewFinder { top.attach($0) })
            .onChange(of: shell.tabTaps[tab] ?? 0) {
                if !top.isAtTop { top.scrollToTop() }
            }
    }
}
