import Foundation
import Testing
@testable import Stow

struct YtDlpUpdaterTests {
    @Test func parsesSHA256Sums() {
        let a = String(repeating: "a", count: 64)
        let b = String(repeating: "B", count: 64)
        let text = """
        \(a)  yt-dlp
        \(b) *yt-dlp_macos
        not a checksum line
        1234  yt-dlp_linux

        \(a)  yt-dlp_macos.zip
        """
        let sums = SHA256Sums.parse(text)
        #expect(sums == ["yt-dlp": a, "yt-dlp_macos": b.lowercased(), "yt-dlp_macos.zip": a])
        #expect(SHA256Sums.parse("") == [:])
    }

    @Test func hashesAFile() throws {
        let file = FileManager.default.temporaryDirectory.appending(path: "stow-hash-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: file) }
        try Data("abc".utf8).write(to: file)
        #expect(try SHA256Sums.digest(of: file) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test func readsTheVersionOfABinary() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: "stow-bin-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let fake = directory.appending(path: "yt-dlp")
        try Data("#!/bin/sh\necho 2026.11.23\n".utf8).write(to: fake)
        try FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: fake.path)
        #expect(try await YtDlpUpdater.version(of: fake) == DottedVersion("2026.11.23"))

        try Data("#!/bin/sh\necho broken >&2\nexit 3\n".utf8).write(to: fake)
        await #expect(throws: UpdateError.self) { try await YtDlpUpdater.version(of: fake) }
    }

    // MARK: Fakes

    private func temporaryDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appending(path: "stow-bin-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory
    }

    private func writeScript(_ text: String, to url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data("#!/bin/sh\n\(text)\n".utf8).write(to: url)
        try FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: url.path)
    }

    /// A folder laid out like yt-dlp_macos.zip: the executable (printing `version`) and `_internal`.
    private func makeFolderBuild(at folder: URL, version: String = "2026.11.23") throws {
        try writeScript("echo \(version)", to: folder.appending(path: "yt-dlp_macos"))
        try FileManager.default.createDirectory(at: folder.appending(path: "_internal"), withIntermediateDirectories: true)
        try Data("lib".utf8).write(to: folder.appending(path: "_internal/lib.dylib"))
    }

    /// Zips the contents of `folder` (not the folder itself), like the release's zip.
    private func zip(_ folder: URL, to zip: URL) async throws {
        let result = try await UpdateProcess.run(URL(filePath: "/usr/bin/ditto"), ["-c", "-k", folder.path, zip.path])
        #expect(result.exitCode == 0)
    }

    private func modified(_ url: URL) throws -> Date? {
        try FileManager.default.attributesOfItem(atPath: url.path)[.modificationDate] as? Date
    }

    // MARK: Launch check

    @MainActor
    @Test func aCopyThatDoesntRunIsRemoved() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let updater = YtDlpUpdater(directory: directory, defaults: nil)
        try writeScript("exit 1", to: updater.singleFile)
        await updater.validateInstalled()
        #expect(updater.installedVersion == nil)
        #expect(!updater.hasFolderBuild)
        #expect(!FileManager.default.fileExists(atPath: updater.singleFile.path))
        #expect(updater.lastError?.hasPrefix("Stow's yt-dlp didn't run, so Homebrew's is used") == true)
    }

    /// A folder build that doesn't run is removed; the old single file is used until it's fixed.
    @MainActor
    @Test func aFolderBuildThatDoesntRunFallsBackToTheSingleFile() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let updater = YtDlpUpdater(directory: directory, defaults: nil)
        try writeScript("exit 1", to: updater.binary)
        try writeScript("echo 2026.10.26", to: updater.singleFile)
        await updater.validateInstalled()
        #expect(updater.installedVersion == DottedVersion("2026.10.26"))
        #expect(!updater.hasFolderBuild)
        #expect(!FileManager.default.fileExists(atPath: updater.folder.path))
        #expect(FileManager.default.fileExists(atPath: updater.singleFile.path))
        #expect(updater.lastError?.hasPrefix("Stow's yt-dlp didn't run, so its older copy is used") == true)
    }

    /// With a folder build that runs, the old single file (and an interrupted update's leftovers) go.
    @MainActor
    @Test func aFolderBuildThatRunsReplacesTheSingleFile() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let updater = YtDlpUpdater(directory: directory, defaults: nil)
        try makeFolderBuild(at: updater.folder, version: "2026.11.23")
        try writeScript("echo 2026.10.26", to: updater.singleFile)
        let leftover = YtDlpUpdater.stagingFolder(in: directory)
        try makeFolderBuild(at: leftover)
        await updater.validateInstalled()
        #expect(updater.installedVersion == DottedVersion("2026.11.23"))
        #expect(updater.hasFolderBuild)
        #expect(updater.lastError == nil)
        #expect(!FileManager.default.fileExists(atPath: updater.singleFile.path))
        #expect(!FileManager.default.fileExists(atPath: leftover.path))
        #expect(try ToolLocator.url(for: "yt-dlp", ownDirectory: directory, searchDirectories: []) == updater.binary)
    }

    // MARK: When it's due

    /// A copy without the folder build gets it at the next hourly look, not a day later, but
    /// only a few times per launch when that keeps failing.
    @MainActor
    @Test func noFolderBuildYetIsDue() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let suite = "stow-tests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set(Date.now, forKey: "ytdlp.lastChecked")
        // Never reachable, so every check fails at once.
        let missing = URL(filePath: directory.appending(path: "no-such-release.json").path)
        let updater = YtDlpUpdater(directory: directory, latestURL: missing, defaults: defaults)

        try writeScript("echo 2026.10.26", to: updater.singleFile)
        await updater.validateInstalled()
        #expect(updater.isDue())
        for _ in 0..<YtDlpUpdater.folderBuildAttemptLimit {
            await updater.update()
            #expect(updater.lastError?.hasPrefix("Couldn't update yt-dlp") == true)
        }
        #expect(!updater.isDue())
        #expect(updater.isDue(now: .now.addingTimeInterval(DailyCheck.interval + 60)))

        // With the folder build in place, only the daily check is due.
        let fresh = YtDlpUpdater(directory: directory, latestURL: missing, defaults: defaults)
        try makeFolderBuild(at: fresh.folder)
        await fresh.validateInstalled()
        #expect(fresh.hasFolderBuild)
        #expect(!fresh.isDue())
    }

    @MainActor
    @Test func waitsForTheAlarm() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: "stow-bin-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        // The URL is never fetched: the alarm blocks first.
        let updater = YtDlpUpdater(directory: directory, latestURL: URL(string: "https://invalid.example")!, defaults: nil,
                                   blocker: { .alarmRunning })
        await updater.update()
        #expect(updater.lastError == "Waiting for the alarm to end.")
        #expect(updater.lastChecked == nil)
        #expect(!FileManager.default.fileExists(atPath: directory.path))
    }

    // MARK: Steps

    @Test func unpacksAndChecksTheFolderBuild() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let source = directory.appending(path: "source")
        try makeFolderBuild(at: source, version: "2026.11.23")
        let archive = directory.appending(path: "yt-dlp_macos.zip")
        try await zip(source, to: archive)
        let sha = try SHA256Sums.digest(of: archive)
        let staged = YtDlpUpdater.stagingFolder(in: directory)

        let version = try await YtDlpUpdater.unpack(archive, sha256: sha.uppercased(), version: DottedVersion("2026.11.23")!, into: staged)
        #expect(version == DottedVersion("2026.11.23"))
        #expect(ToolLocator.isExecutableFile(staged.appending(path: "yt-dlp_macos")))
        #expect(FileManager.default.fileExists(atPath: staged.appending(path: "_internal/lib.dylib").path))

        // Wrong checksum, wrong version: nothing is left staged.
        await #expect(throws: UpdateError.checksum("The yt-dlp download doesn't match SHA2-256SUMS.")) {
            try await YtDlpUpdater.unpack(archive, sha256: String(repeating: "0", count: 64), version: DottedVersion("2026.11.23")!, into: staged)
        }
        #expect(!FileManager.default.fileExists(atPath: staged.path))
        await #expect(throws: UpdateError.bundle("The yt-dlp download is version 2026.11.23, not 2026.12.1.")) {
            try await YtDlpUpdater.unpack(archive, sha256: sha, version: DottedVersion("2026.12.1")!, into: staged)
        }
        #expect(!FileManager.default.fileExists(atPath: staged.path))

        // A zip without yt-dlp_macos at its top.
        let other = directory.appending(path: "other")
        try writeScript("echo 2026.11.23", to: other.appending(path: "nested/yt-dlp_macos"))
        let wrong = directory.appending(path: "wrong.zip")
        try await zip(other, to: wrong)
        await #expect(throws: UpdateError.bundle("yt-dlp_macos.zip has no yt-dlp_macos in it.")) {
            try await YtDlpUpdater.unpack(wrong, sha256: try SHA256Sums.digest(of: wrong), version: DottedVersion("2026.11.23")!, into: staged)
        }
        #expect(!FileManager.default.fileExists(atPath: staged.path))
    }

    @Test func commitSwapsTheFolderInPlace() throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let folder = directory.appending(path: "yt-dlp_macos")
        let staged = directory.appending(path: "yt-dlp_macos.download")
        let marker = { (url: URL) in try String(contentsOf: url.appending(path: "marker"), encoding: .utf8) }

        // First install: one rename.
        try FileManager.default.createDirectory(at: staged, withIntermediateDirectories: true)
        try Data("old".utf8).write(to: staged.appending(path: "marker"))
        try YtDlpUpdater.commit(staged, to: folder)
        #expect(try marker(folder) == "old")
        #expect(!FileManager.default.fileExists(atPath: staged.path))

        // Update: swapped in, and the old folder is deleted.
        try FileManager.default.createDirectory(at: staged, withIntermediateDirectories: true)
        try Data("new".utf8).write(to: staged.appending(path: "marker"))
        try YtDlpUpdater.commit(staged, to: folder)
        #expect(try marker(folder) == "new")
        #expect(!FileManager.default.fileExists(atPath: staged.path))
        #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path) == ["yt-dlp_macos"])

        // Nothing staged: the installed folder stays.
        #expect(throws: UpdateError.self) { try YtDlpUpdater.commit(staged, to: folder) }
        #expect(try marker(folder) == "new")
        try? FileManager.default.removeItem(at: folder)
        #expect(throws: UpdateError.self) { try YtDlpUpdater.commit(staged, to: folder) }
    }

    /// The whole switch offline: a copy with only the single file gets the same release's folder
    /// build (served from files), and the single file is deleted.
    @MainActor
    @Test func switchesASingleFileCopyToTheFolderBuild() async throws {
        let directory = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let server = directory.appending(path: "server")
        let source = directory.appending(path: "source")
        try makeFolderBuild(at: source, version: "2026.11.23")
        try FileManager.default.createDirectory(at: server, withIntermediateDirectories: true)
        let archive = server.appending(path: "yt-dlp_macos.zip")
        try await zip(source, to: archive)
        let sums = server.appending(path: "SHA2-256SUMS")
        try Data("\(try SHA256Sums.digest(of: archive))  yt-dlp_macos.zip\n\(String(repeating: "a", count: 64))  yt-dlp_macos\n".utf8).write(to: sums)
        let latest = server.appending(path: "latest.json")
        try Data("""
        {"tag_name": "2026.11.23", "draft": false, "prerelease": false, "assets": [
         {"name": "yt-dlp_macos", "browser_download_url": "\(server.appending(path: "missing").absoluteString)"},
         {"name": "yt-dlp_macos.zip", "browser_download_url": "\(archive.absoluteString)"},
         {"name": "SHA2-256SUMS", "browser_download_url": "\(sums.absoluteString)"}]}
        """.utf8).write(to: latest)

        let bin = directory.appending(path: "bin")
        var logs: [String] = []
        let updater = YtDlpUpdater(directory: bin, latestURL: latest, defaults: nil, log: { logs.append($1) }, singleFileGrace: .zero)
        try writeScript("echo 2026.11.23", to: updater.singleFile)
        await updater.validateInstalled()
        #expect(updater.installedVersion == DottedVersion("2026.11.23"))
        #expect(!updater.hasFolderBuild)
        #expect(updater.isDue())

        // Same version, but not the folder build yet: switched.
        await updater.update()
        #expect(updater.lastError == nil)
        #expect(updater.hasFolderBuild)
        #expect(updater.installedVersion == DottedVersion("2026.11.23"))
        #expect(ToolLocator.isExecutableFile(updater.binary))
        #expect(!FileManager.default.fileExists(atPath: updater.singleFile.path))
        #expect(try FileManager.default.contentsOfDirectory(atPath: bin.path) == ["yt-dlp_macos"])
        #expect(try ToolLocator.url(for: "yt-dlp", ownDirectory: bin, searchDirectories: []) == updater.binary)
        #expect(logs == ["Switched Stow's yt-dlp 2026.11.23 to the 2026.11.23 folder build, which starts at once."])

        // Current now: nothing is downloaded again.
        let before = try modified(updater.binary)
        await updater.update()
        #expect(try modified(updater.binary) == before)
        #expect(logs.count == 1)
    }

    /// The real yt-dlp release from GitHub into a temporary folder.
    /// Run with TEST_RUNNER_STOW_NETWORK_TESTS=1 xcodebuild test.
    @MainActor
    @Test(.enabled(if: ProcessInfo.processInfo.environment["STOW_NETWORK_TESTS"] != nil), .timeLimit(.minutes(5)))
    func installsTheRealLatestRelease() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: "stow-ytdlp-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        var logs: [String] = []
        let updater = YtDlpUpdater(directory: directory, defaults: nil, log: { logs.append($1) })
        await updater.update()
        #expect(updater.lastError == nil)
        let release = try await YtDlpUpdater.latestRelease(from: UpdateEndpoints.ytDlpLatest)
        #expect(updater.installedVersion == release.version)
        #expect(updater.hasFolderBuild)
        #expect(ToolLocator.isExecutableFile(updater.binary))
        #expect(!BundleInstaller.hasQuarantine(in: updater.folder))
        #expect(try ToolLocator.url(for: "yt-dlp", ownDirectory: directory) == updater.binary)
        #expect(logs.contains("Installed yt-dlp \(release.version) for Stow."))
        print("yt-dlp \(release.version) installed at \(updater.binary.path)")

        // Already current: nothing is downloaded again.
        let before = try modified(updater.binary)
        await updater.update()
        #expect(try modified(updater.binary) == before)
        // A fresh launch finds and runs it.
        let relaunched = YtDlpUpdater(directory: directory, defaults: nil)
        await relaunched.validateInstalled()
        #expect(relaunched.installedVersion == release.version)
        #expect(relaunched.hasFolderBuild)
        // The folder build starts at once (the single file took about 7 s every time).
        let clock = ContinuousClock()
        let elapsed = try await clock.measure { _ = try await YtDlpUpdater.version(of: updater.binary) }
        print("yt-dlp --version took \(elapsed)")
        #expect(elapsed < .seconds(3))
    }
}
