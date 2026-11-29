import Foundation
import Observation

/// Keeps Stow's own yt-dlp (the official macOS folder build, `yt-dlp_macos.zip`) current, so a
/// YouTube change is fixed as soon as yt-dlp ships the fix. It lives in Application
/// Support/Stow/bin/yt-dlp_macos/ (the `yt-dlp_macos` executable and its `_internal` folder), which
/// `ToolLocator` prefers over Homebrew's; without it (or when it doesn't run) Homebrew's is used.
/// Earlier versions kept the single-file build at bin/yt-dlp, which unpacks itself on every run
/// (about 7 s each time); a copy that only has that one is switched at the next check, and the file
/// is deleted once the folder build is in place.
/// Checked at launch and then at most once a day; never while the alarm runs or is near.
@MainActor
@Observable
final class YtDlpUpdater {
    /// The version of Stow's copy; nil when there is none (Homebrew's is used).
    private(set) var installedVersion: DottedVersion?
    /// Whether Stow's copy is the folder build (false: none, or only the old single file).
    private(set) var hasFolderBuild = false
    private(set) var isUpdating = false
    private(set) var lastChecked: Date?
    /// Why the last check or update failed; nil once one succeeds.
    private(set) var lastError: String?

    @ObservationIgnored let directory: URL
    @ObservationIgnored private let latestURL: URL
    @ObservationIgnored private let defaults: UserDefaults?
    @ObservationIgnored private let blocker: @MainActor () -> UpdateGate.Block?
    @ObservationIgnored private let log: @MainActor (LogLevel, String) -> Void
    /// How long the old single file stays after the switch: a run that started on it just before
    /// may still need it (the single-file build re-runs its own file once it has unpacked itself).
    @ObservationIgnored private let singleFileGrace: Duration
    @ObservationIgnored private var loop: Task<Void, Never>?
    /// While the launch check runs, an update waits for the next look (they'd both set what's installed).
    @ObservationIgnored private var isValidating = false
    /// Checks this launch that ended without the folder build. Getting it is due at every hourly
    /// look until it's there, but only this many times per launch (each one downloads ~55 MB);
    /// after that the daily check tries again.
    @ObservationIgnored private var folderBuildAttempts = 0
    nonisolated static let folderBuildAttemptLimit = 3

    private static let lastCheckedKey = "ytdlp.lastChecked"
    /// The folder build's folder in `directory`.
    nonisolated static let folderName = "yt-dlp_macos"
    /// The folder build's executable, relative to `directory` (what `ToolLocator` runs).
    nonisolated static let folderExecutablePath = "\(folderName)/\(YtDlpRelease.executableName)"
    /// The single-file build earlier versions kept, in `directory`.
    nonisolated static let singleFileName = "yt-dlp"

    var folder: URL { directory.appending(path: Self.folderName, directoryHint: .isDirectory) }
    /// The folder build's executable.
    var binary: URL { directory.appending(path: Self.folderExecutablePath) }
    /// The single file earlier versions kept.
    var singleFile: URL { directory.appending(path: Self.singleFileName) }

    init(directory: URL = AppPaths.binDirectory, latestURL: URL = UpdateEndpoints.ytDlpLatest,
         defaults: UserDefaults? = .standard, blocker: @escaping @MainActor () -> UpdateGate.Block? = { nil },
         log: @escaping @MainActor (LogLevel, String) -> Void = { _, _ in }, singleFileGrace: Duration = .seconds(5 * 60)) {
        self.directory = directory
        self.singleFileGrace = singleFileGrace
        self.latestURL = latestURL
        self.defaults = defaults
        self.blocker = blocker
        self.log = log
        lastChecked = defaults?.object(forKey: Self.lastCheckedKey) as? Date
    }

    /// Checks that Stow's copy still runs (removing it if not), then updates it when a day has
    /// passed since the last check or it isn't the folder build yet, and looks again every hour.
    func start() {
        loop?.cancel()
        loop = Task { [weak self] in
            await self?.validateInstalled()
            while !Task.isCancelled {
                guard let self else { return }
                if self.isDue() { await self.update() }
                try? await Task.sleep(for: DailyCheck.tick)
            }
        }
    }

    /// A day since the last check, or no folder build yet (a few times per launch).
    func isDue(now: Date = .now) -> Bool {
        DailyCheck.isDue(lastChecked: lastChecked, now: now)
            || (!hasFolderBuild && folderBuildAttempts < Self.folderBuildAttemptLimit)
    }

    /// Runs Stow's copy with --version: the folder build when it's there, else the old single
    /// file. One that doesn't run is deleted, so the next one (or Homebrew's) is used. With a
    /// folder build that runs, the old single file is deleted.
    func validateInstalled() async {
        guard !isUpdating, !isValidating else { return }
        isValidating = true
        defer { isValidating = false }
        Self.removeLeftovers(in: directory)
        if FileManager.default.fileExists(atPath: folder.path) {
            do {
                installedVersion = try await Self.version(of: binary)
                hasFolderBuild = true
                Self.removeSingleFile(in: directory)
                return
            } catch {
                try? FileManager.default.removeItem(at: folder)
                warnDidntRun(error, fallback: ToolLocator.isExecutableFile(singleFile) ? "its older copy" : "Homebrew's")
            }
        }
        hasFolderBuild = false
        guard FileManager.default.fileExists(atPath: singleFile.path) else {
            installedVersion = nil
            return
        }
        do {
            installedVersion = try await Self.version(of: singleFile)
        } catch {
            try? FileManager.default.removeItem(at: singleFile)
            installedVersion = nil
            warnDidntRun(error, fallback: "Homebrew's")
        }
    }

    /// Deletes the old single file after `singleFileGrace` (nothing new starts on it: `ToolLocator`
    /// and the stream wrapper take the folder build first); at the latest, the next launch does.
    private func removeSingleFileSoon() {
        guard singleFileGrace > .zero else { return Self.removeSingleFile(in: directory) }
        Task { [directory, singleFileGrace] in
            try? await Task.sleep(for: singleFileGrace)
            Self.removeSingleFile(in: directory)
        }
    }

    private func warnDidntRun(_ error: any Error, fallback: String) {
        lastError = "Stow's yt-dlp didn't run, so \(fallback) is used: \((error as? UpdateError)?.errorDescription ?? error.logDescription)"
        log(.warning, lastError ?? "")
    }

    /// Updates to yt-dlp's latest release if it's newer than Stow's copy, or Stow's copy isn't
    /// the folder build (or there is none). Returns without doing anything while the alarm runs
    /// or is near (it's tried again later).
    func update() async {
        guard !isUpdating, !isValidating else { return }
        if let block = blocker() {
            lastError = block.ytDlpMessage
            return
        }
        isUpdating = true
        defer {
            isUpdating = false
            if !hasFolderBuild { folderBuildAttempts += 1 }
        }
        do {
            let release = try await Self.latestRelease(from: latestURL)
            lastChecked = .now
            defaults?.set(lastChecked, forKey: Self.lastCheckedKey)
            if hasFolderBuild, let installedVersion, installedVersion >= release.version {
                lastError = nil
                return
            }
            let staged = try await Self.prepare(release, in: directory)
            if let block = blocker() {
                try? FileManager.default.removeItem(at: staged.folder)
                lastError = block.ytDlpMessage
                return
            }
            try Self.commit(staged.folder, to: folder)
            let previous = installedVersion
            let switched = !hasFolderBuild && previous != nil
            installedVersion = staged.version
            hasFolderBuild = true
            lastError = nil
            removeSingleFileSoon()
            log(.info, switched ? "Switched Stow's yt-dlp \(previous!) to the \(staged.version) folder build, which starts at once."
                : previous == nil ? "Installed yt-dlp \(staged.version) for Stow." : "Updated yt-dlp from \(previous!) to \(staged.version).")
        } catch {
            lastError = "Couldn't update yt-dlp: \((error as? UpdateError)?.errorDescription ?? error.logDescription)"
            log(.warning, lastError ?? "")
        }
    }

    // MARK: Steps (static, so tests can run them against a temporary folder)

    nonisolated static func latestRelease(from url: URL) async throws -> YtDlpRelease {
        let release = try GitHubRelease.decodeOne(try await UpdateEndpoints.fetch(url))
        guard let parsed = YtDlpRelease(release: release) else {
            throw UpdateError.bundle("yt-dlp's latest release (\(release.tagName)) has no \(YtDlpRelease.zipName).")
        }
        return parsed
    }

    /// The download, and the folder it's unpacked into, next to where the folder build goes.
    nonisolated static func downloadedZip(in directory: URL) -> URL { directory.appending(path: "\(folderName).zip.download") }
    nonisolated static func stagingFolder(in directory: URL) -> URL {
        directory.appending(path: "\(folderName).download", directoryHint: .isDirectory)
    }

    /// Downloads the release's yt-dlp_macos.zip next to where it goes, checks it against the
    /// release's SHA2-256SUMS and unpacks it (`unpack`). Returns the staged folder and its version.
    nonisolated static func prepare(_ release: YtDlpRelease, in directory: URL) async throws -> (folder: URL, version: DottedVersion) {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let sums = SHA256Sums.parse(String(decoding: try await UpdateEndpoints.fetch(release.checksumsURL), as: UTF8.self))
        guard let expected = sums[YtDlpRelease.zipName] else {
            throw UpdateError.checksum("\(YtDlpRelease.checksumsName) has no line for \(YtDlpRelease.zipName).")
        }
        let zip = downloadedZip(in: directory)
        defer { try? FileManager.default.removeItem(at: zip) }
        try await FileDownload.download(release.zipURL, to: zip)
        let staged = stagingFolder(in: directory)
        let version = try await unpack(zip, sha256: expected, version: release.version, into: staged)
        return (staged, version)
    }

    /// Checks `zip` against `sha256`, unzips it into `staged` (replaced if there), clears
    /// quarantine and runs its yt-dlp_macos, which has to say it's `version`. Returns that
    /// version; on any failure `staged` is removed.
    nonisolated static func unpack(_ zip: URL, sha256: String, version expected: DottedVersion,
                                   into staged: URL) async throws -> DottedVersion {
        try? FileManager.default.removeItem(at: staged)
        do {
            guard try SHA256Sums.digest(of: zip) == sha256.lowercased() else {
                throw UpdateError.checksum("The yt-dlp download doesn't match \(YtDlpRelease.checksumsName).")
            }
            let result = try await UpdateProcess.run(URL(filePath: "/usr/bin/ditto"), ["-x", "-k", zip.path, staged.path])
            guard result.exitCode == 0 else { throw UpdateError.bundle("Couldn't unzip yt-dlp: \(result.stderr.suffix(300))") }
            let executable = staged.appending(path: YtDlpRelease.executableName)
            guard ToolLocator.isExecutableFile(executable) else {
                throw UpdateError.bundle("\(YtDlpRelease.zipName) has no \(YtDlpRelease.executableName) in it.")
            }
            try BundleInstaller.removeQuarantine(in: staged)
            let version = try await version(of: executable)
            guard version == expected else {
                throw UpdateError.bundle("The yt-dlp download is version \(version), not \(expected).")
            }
            return version
        } catch {
            try? FileManager.default.removeItem(at: staged)
            throw error
        }
    }

    /// Puts the staged folder at `folder` in one atomic swap (one rename when there's none yet),
    /// then deletes the old one. On failure `folder` is left as it was and `staged` is removed.
    nonisolated static func commit(_ staged: URL, to folder: URL) throws {
        defer { try? FileManager.default.removeItem(at: staged) }
        if FileManager.default.fileExists(atPath: folder.path) {
            // Afterwards `staged` holds the old folder.
            try BundleInstaller.swap(installed: folder, with: staged)
        } else {
            guard FileManager.default.fileExists(atPath: staged.path) else { throw UpdateError.install("\(staged.path) is missing.") }
            guard rename(staged.path, folder.path) == 0 else {
                throw UpdateError.install("Couldn't put yt-dlp in place: \(String(cString: strerror(errno)))")
            }
        }
    }

    /// Deletes the single file earlier versions kept (a running one keeps going).
    nonisolated static func removeSingleFile(in directory: URL) {
        try? FileManager.default.removeItem(at: directory.appending(path: singleFileName))
    }

    /// Deletes what an update cut short left behind (the download and its staging folder).
    nonisolated static func removeLeftovers(in directory: URL) {
        try? FileManager.default.removeItem(at: downloadedZip(in: directory))
        try? FileManager.default.removeItem(at: stagingFolder(in: directory))
        try? FileManager.default.removeItem(at: directory.appending(path: "\(singleFileName).download"))
    }

    /// `yt-dlp --version`. The single-file build unpacks itself on each run, and macOS checks a new
    /// folder build's libraries on its first run, so that can be slow.
    nonisolated static func version(of binary: URL) async throws -> DottedVersion {
        let result = try await UpdateProcess.run(binary, ["--ignore-config", "--version"], timeout: .seconds(90))
        guard result.exitCode == 0 else {
            throw UpdateError.tool("yt-dlp --version failed (exit \(result.exitCode)): \(result.stderr.suffix(300))")
        }
        guard let line = result.stdout.split(whereSeparator: \.isNewline).last, let version = DottedVersion(String(line)) else {
            throw UpdateError.tool("yt-dlp printed no version: \(result.stdout.prefix(200))")
        }
        return version
    }
}

#if DEBUG
extension YtDlpUpdater {
    /// For previews and snapshots.
    static func preview(version: DottedVersion?) -> YtDlpUpdater {
        let updater = YtDlpUpdater(directory: FileManager.default.temporaryDirectory.appending(path: "stow-preview-bin"), defaults: nil)
        updater.installedVersion = version
        updater.hasFolderBuild = version != nil
        updater.lastChecked = .now.addingTimeInterval(-2 * 3600)
        return updater
    }
}
#endif
