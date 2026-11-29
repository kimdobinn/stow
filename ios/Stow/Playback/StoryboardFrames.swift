import ImageIO
import Observation
import StowKit
import UIKit

/// While scrubbing a streamed video: YouTube's preview frame near the finger, from the video's
/// storyboard (sheets of small frames, see `Storyboard`). A sheet is fetched the first time the
/// finger reaches it and kept in memory for the video (the latest few dozen), so going back over
/// the bar shows its frames at once. The chapter cards take their pictures from here too.
@MainActor
@Observable
final class StoryboardFrames {
    /// The frame for the latest `show`, once its sheet is here (the one before meanwhile).
    private(set) var image: UIImage?

    @ObservationIgnored private(set) var storyboard: Storyboard?
    @ObservationIgnored private var sheets: [URL: CGImage] = [:]
    /// Most recently used last.
    @ObservationIgnored private var recent: [URL] = []
    @ObservationIgnored private var loading: [URL: Task<CGImage?, Never>] = [:]
    /// The time the finger is at.
    @ObservationIgnored private var wanted: Double?

    /// Sheets kept at most (each is about 2 MB decoded).
    static let maxSheets = 24

    /// The storyboard of the video playing; another one forgets the sheets of the last.
    func use(_ storyboard: Storyboard?) {
        guard storyboard != self.storyboard else { return }
        self.storyboard = storyboard
        for task in loading.values { task.cancel() }
        loading = [:]
        sheets = [:]
        recent = []
        wanted = nil
        image = nil
    }

    /// Shows the frame at `seconds`: at once when its sheet is here, else once it's fetched
    /// (unless the finger has moved on to another sheet by then).
    func show(_ seconds: Double) {
        guard let storyboard, let frame = storyboard.frame(at: seconds) else { return }
        wanted = seconds
        if let sheet = sheets[frame.sheet] {
            touch(frame.sheet)
            image = Self.crop(sheet, frame.rect)
            return
        }
        Task {
            guard let sheet = await load(frame.sheet), let wanted, storyboard == self.storyboard,
                  let now = storyboard.frame(at: wanted), now.sheet == frame.sheet else { return }
            image = Self.crop(sheet, now.rect)
        }
    }

    /// The frame at `seconds` (fetching its sheet when needed), for a chapter's picture.
    func frame(at seconds: Double) async -> UIImage? {
        guard let storyboard, let frame = storyboard.frame(at: seconds),
              let sheet = await load(frame.sheet), storyboard == self.storyboard else { return nil }
        return Self.crop(sheet, frame.rect)
    }

    // MARK: - Sheets

    private func load(_ url: URL) async -> CGImage? {
        if let sheet = sheets[url] {
            touch(url)
            return sheet
        }
        let task = loading[url] ?? {
            let task = Task.detached(priority: .userInitiated) { await Self.download(url) }
            loading[url] = task
            return task
        }()
        let sheet = await task.value
        guard loading[url] == task else { return sheet }
        loading[url] = nil
        if let sheet {
            sheets[url] = sheet
            touch(url)
        }
        return sheet
    }

    private func touch(_ url: URL) {
        recent.removeAll { $0 == url }
        recent.append(url)
        while recent.count > Self.maxSheets { sheets[recent.removeFirst()] = nil }
    }

    nonisolated private static func download(_ url: URL) async -> CGImage? {
        guard let (data, response) = try? await URLSession.shared.data(from: url),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
    }

    /// The frame's part of the sheet (kept inside it, should a sheet come smaller than listed).
    private static func crop(_ sheet: CGImage, _ rect: CGRect) -> UIImage? {
        let bounds = CGRect(x: 0, y: 0, width: sheet.width, height: sheet.height)
        let part = rect.intersection(bounds)
        guard !part.isNull, part.width >= 1, part.height >= 1, let frame = sheet.cropping(to: part) else { return nil }
        return UIImage(cgImage: frame)
    }
}
