import Foundation
import Observation

/// Settings, in UserDefaults. Observable, so views follow changes.
@MainActor
@Observable
public final class Prefs {
    @ObservationIgnored private let defaults: UserDefaults

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        wifiOnly = defaults.object(forKey: Keys.wifiOnly) as? Bool ?? true
        downloadSort = defaults.string(forKey: Keys.sort).flatMap(DownloadSort.init(rawValue:)) ?? .recentlyDownloaded
        groupByChannel = defaults.bool(forKey: Keys.group)
        quality = (defaults.string(forKey: Keys.quality).flatMap(DownloadQuality.init(rawValue:)) ?? .p1080).supported
        autoplay = defaults.bool(forKey: Keys.autoplay)
        loadAheadOnMobile = defaults.bool(forKey: Keys.loadAheadOnMobile)
        calm = defaults.bool(forKey: Keys.calm)
        grayscale = defaults.bool(forKey: Keys.grayscale)
        theme = defaults.string(forKey: Keys.theme).flatMap(AppTheme.init(rawValue:)) ?? .system
        let speed = defaults.double(forKey: Keys.speed)
        playbackSpeed = Self.playbackSpeeds.contains(speed) ? speed : 1
        streamQuality = defaults.string(forKey: Keys.streamQuality).flatMap(StreamQuality.init(rawValue:)) ?? .auto
        videoSize = defaults.string(forKey: Keys.videoSize).flatMap(VideoSize.init(rawValue:)) ?? .large
        pickedTitleLanguage = defaults.string(forKey: Keys.titleLanguage).flatMap(TitleLanguage.init(rawValue:))
        language = defaults.string(forKey: Keys.language).flatMap(LanguageChoice.init(rawValue:)) ?? .system
        recentSearches = (defaults.stringArray(forKey: Keys.recentSearches) ?? []).filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        watchedHere = Set(defaults.stringArray(forKey: Keys.watchedHere) ?? [])
        deleteWatchedAfter = defaults.string(forKey: Keys.deleteWatchedAfter).flatMap(WatchedCleanup.init(rawValue:)) ?? .never
        // Settings of older versions: automatic downloads, and using the app with the Mac or on its own.
        for key in ["autoDownloadChannels", "appMode"] { defaults.removeObject(forKey: key) }
    }

    /// Download only on Wi-Fi (default) or also on mobile data.
    public private(set) var wifiOnly: Bool
    /// Use `Repository.setWifiOnly`, which also re-checks the waiting downloads.
    public func setWifiOnly(_ on: Bool) { wifiOnly = on; defaults.set(on, forKey: Keys.wifiOnly) }

    public var downloadSort: DownloadSort { didSet { defaults.set(downloadSort.rawValue, forKey: Keys.sort) } }
    public var groupByChannel: Bool { didSet { defaults.set(groupByChannel, forKey: Keys.group) } }

    /// The highest resolution a download takes (less when the video has nothing that high).
    /// Only `DownloadQuality.available` qualities stick; others fall back to the best available.
    public var downloadQuality: DownloadQuality {
        get { quality }
        set {
            quality = newValue.supported
            defaults.set(quality.rawValue, forKey: Keys.quality)
        }
    }
    private var quality: DownloadQuality

    /// Play the next video when one ends (off: stop with a "done" screen).
    public var autoplay: Bool { didSet { defaults.set(autoplay, forKey: Keys.autoplay) } }
    /// The start of videos on screen loads ahead of a tap on mobile data too, not just on Wi-Fi.
    public var loadAheadOnMobile: Bool { didSet { defaults.set(loadAheadOnMobile, forKey: Keys.loadAheadOnMobile) } }
    /// Titles only: no thumbnails anywhere.
    public var calm: Bool { didSet { defaults.set(calm, forKey: Keys.calm) } }
    /// The app in black and white (not the video itself).
    public var grayscale: Bool { didSet { defaults.set(grayscale, forKey: Keys.grayscale) } }
    /// How the app looks: following the phone, light, dark or warm paper.
    public var theme: AppTheme { didSet { defaults.set(theme.rawValue, forKey: Keys.theme) } }

    public static let playbackSpeeds: [Double] = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]
    /// The player's speed, kept between videos and launches.
    public var playbackSpeed: Double { didSet { defaults.set(playbackSpeed, forKey: Keys.speed) } }
    /// The most a streamed video starts at (the player can change it for the video playing).
    public var streamQuality: StreamQuality { didSet { defaults.set(streamQuality.rawValue, forKey: Keys.streamQuality) } }
    /// How big videos are in the feeds (Home, Subscriptions, search results).
    public var videoSize: VideoSize { didSet { defaults.set(videoSize.rawValue, forKey: Keys.videoSize) } }

    /// The app's language: the phone's own (the default), English or Korean. The app follows it
    /// at once (`AppLanguage`); what iOS itself writes on screen follows from the next launch,
    /// through "AppleLanguages" in the app's defaults.
    public var language: LanguageChoice {
        didSet {
            defaults.set(language.rawValue, forKey: Keys.language)
            if let languages = language.appleLanguages {
                defaults.set(languages, forKey: Keys.appleLanguages)
            } else {
                defaults.removeObject(forKey: Keys.appleLanguages)
            }
            onTitleLanguageChange?()
        }
    }

    /// Which titles videos have: the channel's own or its English ones. Until one is picked it
    /// goes by the app's language.
    public var titleLanguage: TitleLanguage {
        get { pickedTitleLanguage ?? .standard(korean: language.isKorean(phoneLanguages: LanguageChoice.phoneLanguages)) }
        set {
            pickedTitleLanguage = newValue
            defaults.set(newValue.rawValue, forKey: Keys.titleLanguage)
            onTitleLanguageChange?()
        }
    }
    private var pickedTitleLanguage: TitleLanguage?
    /// `titleLanguage` may have changed (the Repository rebuilds its items).
    @ObservationIgnored var onTitleLanguageChange: (() -> Void)?

    // Recent searches

    /// What you searched YouTube for, latest first (at most 20).
    public private(set) var recentSearches: [String]

    public func addRecentSearch(_ query: String) {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\n", with: " ")
        guard !q.isEmpty else { return }
        let rest = recentSearches.filter { $0.caseInsensitiveCompare(q) != .orderedSame }
        saveRecentSearches(Array(([q] + rest).prefix(Self.recentSearchLimit)))
    }

    public func removeRecentSearch(_ query: String) { saveRecentSearches(recentSearches.filter { $0 != query }) }

    public func clearRecentSearches() { saveRecentSearches([]) }

    static let recentSearchLimit = 20

    private func saveRecentSearches(_ list: [String]) {
        recentSearches = list
        defaults.set(list, forKey: Keys.recentSearches)
    }

    /// Watched downloads go by themselves this long after you last watched them.
    public var deleteWatchedAfter: WatchedCleanup { didSet { defaults.set(deleteWatchedAfter.rawValue, forKey: Keys.deleteWatchedAfter) } }

    // Watched here

    /// Videos watched on this phone (or on YouTube, or on the Mac before the phone worked alone).
    public private(set) var watchedHere: Set<String>

    public func setWatchedHere(_ id: String, _ watched: Bool) {
        if watched { watchedHere.insert(id) } else { watchedHere.remove(id) }
        defaults.set(watchedHere.sorted(), forKey: Keys.watchedHere)
    }

    public func addWatchedHere(_ ids: Set<String>) {
        guard !ids.isSubset(of: watchedHere) else { return }
        watchedHere.formUnion(ids)
        defaults.set(watchedHere.sorted(), forKey: Keys.watchedHere)
    }

    // The pairing with the Mac of older versions (see MacHandover)

    /// The Firebase project this phone was paired through; nil once its channels were copied here.
    var macPairing: String? { defaults.string(forKey: Keys.project) }

    func clearMacPairing() {
        defaults.removeObject(forKey: Keys.project)
        defaults.removeObject(forKey: Keys.key)
    }

    // YouTube sign-in

    /// The Home banner after YouTube signed the phone out was closed (until the next time).
    public var expiredBannerClosed: Bool {
        get { defaults.bool(forKey: Keys.expiredBannerClosed) }
        set { defaults.set(newValue, forKey: Keys.expiredBannerClosed) }
    }

    /// After the Mac's channels were copied here: Home suggests signing in to YouTube, once.
    public var signInPromptPending: Bool {
        get { defaults.bool(forKey: Keys.signInPrompt) }
        set { defaults.set(newValue, forKey: Keys.signInPrompt) }
    }

    // yt-dlp

    /// When the app last updated yt-dlp (YouTube changes often).
    public var lastYtDlpUpdate: Date? {
        get { defaults.object(forKey: Keys.ytDlpUpdate) as? Date }
        set { defaults.set(newValue, forKey: Keys.ytDlpUpdate) }
    }

    enum Keys {
        static let wifiOnly = "wifiOnly"
        static let project = "pairedProject"
        static let key = "pairingKey"
        static let ytDlpUpdate = "lastYtDlpUpdate"
        static let sort = "downloadSort"
        static let autoplay = "autoplay"
        static let loadAheadOnMobile = "loadAheadOnMobile"
        static let calm = "calm"
        static let grayscale = "grayscale"
        static let watchedHere = "watchedHere"
        static let group = "groupByChannel"
        static let theme = "theme"
        static let quality = "downloadQuality"
        static let recentSearches = "recentSearches"
        static let speed = "playbackSpeed"
        static let streamQuality = "streamQuality"
        static let videoSize = "videoSize"
        static let language = "language"
        static let titleLanguage = "titleLanguage"
        static let appleLanguages = "AppleLanguages"
        static let expiredBannerClosed = "standaloneExpiredBannerClosed"
        static let signInPrompt = "standaloneSignInPrompt"
        static let deleteWatchedAfter = "deleteWatchedAfter"
    }
}

/// Demo mode: sample channels and feeds, and no checks (downloads, searches and playing stay real).
public enum Demo {
    /// On with the `-demo` launch argument or a file named "demo" in Application Support.
    public static func isEnabled(arguments: [String] = ProcessInfo.processInfo.arguments,
                                 directory: URL = StowPaths.applicationSupport) -> Bool {
        arguments.contains("-demo") || FileManager.default.fileExists(atPath: directory.appending(path: "demo").path)
    }
}

/// Where StowKit keeps its files.
public enum StowPaths {
    public static var applicationSupport: URL {
        let url = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
}
