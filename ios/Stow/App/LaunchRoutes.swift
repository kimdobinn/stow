import StowKit
import SwiftUI

/// For checking screens without tapping (simulator screenshots): `-tab downloads` picks a tab and
/// `-open settings,report` pushes routes on it. Routes: search, settings (or settings:<tab>: general, account,
/// playback, downloads, about), video-size, video-titles, report, groups, history, ytdlp,
/// account, channels-manage, import, add-channel, signin, channel:<id>,
/// group:<id>, playlist:<id> (or playlist:first), save:<video id> (the
/// save-to-playlist sheet), update (the update sheet, once a check finds one; with `-updates-url`). `-search <text>` runs a search when the search screen opens.
enum LaunchRoutes {
    static func apply(to shell: Shell, repository: Repository, updates: UpdateChecker? = nil,
                      arguments: [String] = ProcessInfo.processInfo.arguments) {
        func value(_ flag: String) -> String? {
            guard let index = arguments.firstIndex(of: flag), index + 1 < arguments.count else { return nil }
            return arguments[index + 1]
        }
        switch value("-tab") {
        case "subscriptions": shell.select(.subscriptions)
        case "downloads": shell.select(.downloads)
        case "you": shell.select(.you)
        default: break
        }
        for part in (value("-open") ?? "").split(separator: ",") {
            let pieces = part.split(separator: ":", maxSplits: 1).map(String.init)
            let argument = pieces.count > 1 ? pieces[1] : ""
            switch pieces[0] {
            case "search": shell.open(.search)
            case "settings": shell.open(SettingsTab(rawValue: argument).map(Route.settingsTab) ?? .settings)
            case "video-size": shell.open(.videoSize)
            case "video-titles": shell.open(.videoTitles)
            case "report": shell.open(.report)
            case "groups": shell.open(.groups)
            case "history": shell.open(.history)
            case "ytdlp": shell.open(.ytdlp)
            case "account": shell.open(.account)
            case "channels-manage": shell.open(.channelsManage)
            case "import": shell.open(.importChannels)
            case "add-channel": shell.addingChannel = true
            case "signin": shell.signingIn = true
            case "channel": shell.open(.channel(argument))
            case "group": shell.open(.group(argument))
            case "playlist":
                if let id = argument == "first" ? repository.playlists.first?.id : argument { shell.open(.playlist(id)) }
            case "save":
                shell.saving = repository.item(argument)
            case "update":
                guard let updates else { break }
                Task {
                    await updates.check()
                    shell.update = updates.available
                }
            default: break
            }
        }
    }

    /// The query `-search` asks for, once per launch.
    static func takeSearch(arguments: [String] = ProcessInfo.processInfo.arguments) -> String? {
        guard !searchTaken, let index = arguments.firstIndex(of: "-search"), index + 1 < arguments.count else { return nil }
        searchTaken = true
        return arguments[index + 1]
    }

    private static var searchTaken = false
}
