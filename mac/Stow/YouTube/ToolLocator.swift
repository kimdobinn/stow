import Foundation

/// Finds command-line tools by absolute path; GUI apps don't inherit the shell PATH.
enum ToolLocator {
    static let searchDirectories = ["/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"]

    /// PATH for child processes, so tools can find their own helpers (yt-dlp → ffmpeg, deno).
    static let childPath = (searchDirectories + ["/bin", "/usr/sbin", "/sbin"]).joined(separator: ":")

    /// Tools Stow keeps as a folder build (an executable next to its libraries, so it starts at
    /// once): the executable's path inside Stow's own directory, tried before a single file there.
    static let ownFolderBuilds = ["yt-dlp": YtDlpUpdater.folderExecutablePath]

    /// Stow's own copy (AppPaths.binDirectory, e.g. the yt-dlp it keeps current: its folder build,
    /// else an older single file) when it's there, else the first one in `searchDirectories`.
    /// Stow's copy is only put in place after it ran, and removed at launch if it no longer runs.
    /// Throws `StowError.toolNotFound`.
    static func url(for tool: String) throws -> URL {
        try url(for: tool, ownDirectory: AppPaths.binDirectory)
    }

    static func url(for tool: String, ownDirectory: URL?, searchDirectories: [String] = searchDirectories) throws -> URL {
        guard let url = candidates(for: tool, ownDirectory: ownDirectory, searchDirectories: searchDirectories)
            .first(where: isExecutableFile) else { throw StowError.toolNotFound(tool) }
        return url
    }

    /// Every place `tool` may be, in the order `url(for:)` tries them (whether there or not).
    static func candidates(for tool: String, ownDirectory: URL? = AppPaths.binDirectory,
                           searchDirectories: [String] = searchDirectories) -> [URL] {
        var urls: [URL] = []
        if let ownDirectory {
            if let folderBuild = ownFolderBuilds[tool] { urls.append(ownDirectory.appending(path: folderBuild)) }
            urls.append(ownDirectory.appending(path: tool))
        }
        return urls + searchDirectories.map { URL(filePath: $0).appending(path: tool) }
    }

    /// An executable file (a folder is "executable" too: it can be searched).
    static func isExecutableFile(_ url: URL) -> Bool {
        var isDirectory: ObjCBool = false
        return FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory) && !isDirectory.boolValue
            && FileManager.default.isExecutableFile(atPath: url.path)
    }
}
