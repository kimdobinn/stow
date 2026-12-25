import Foundation
import Testing
@testable import StowKit

/// Korean: every text the app writes has one, and the pieces that build text (counts, times,
/// values put into a sentence) come out right.
@Suite struct LocalizationTests {
    // MARK: - The language picked

    @Test func thePhonesLanguageDecidesUntilOneIsPicked() {
        #expect(LanguageChoice.system.isKorean(phoneLanguages: ["ko-KR", "en-US"]))
        #expect(LanguageChoice.system.isKorean(phoneLanguages: ["ko"]))
        // Korean further down the phone's list isn't the phone's language.
        #expect(!LanguageChoice.system.isKorean(phoneLanguages: ["en-KR", "ko-KR"]))
        #expect(!LanguageChoice.system.isKorean(phoneLanguages: ["ja-JP"]))
        #expect(!LanguageChoice.system.isKorean(phoneLanguages: []))
        #expect(LanguageChoice.ko.isKorean(phoneLanguages: ["en-US"]))
        #expect(!LanguageChoice.en.isKorean(phoneLanguages: ["ko-KR"]))
    }

    @MainActor @Test func theChoiceIsKeptAndTellsIOSToo() {
        let defaults = freshDefaults()
        #expect(Prefs(defaults: defaults).language == .system)
        Prefs(defaults: defaults).language = .ko
        #expect(Prefs(defaults: defaults).language == .ko)
        #expect(defaults.string(forKey: "language") == "ko")
        // iOS's own words (Cancel in a search field) follow from the next launch.
        #expect(defaults.stringArray(forKey: "AppleLanguages") == ["ko"])
        Prefs(defaults: defaults).language = .en
        #expect(defaults.stringArray(forKey: "AppleLanguages") == ["en"])
        // Back to the phone's own: nothing of the app's is left in its way (what's read then is
        // the list of the machine the test runs on).
        Prefs(defaults: defaults).language = .system
        #expect(defaults.stringArray(forKey: "AppleLanguages") == UserDefaults.standard.stringArray(forKey: "AppleLanguages"))
        defaults.set("klingon", forKey: "language")
        #expect(Prefs(defaults: defaults).language == .system)
    }

    @Test func aLanguageNamesItselfInItsOwnWords() {
        #expect(LanguageChoice.en.label == "English")
        #expect(LanguageChoice.ko.label == "한국어")
        #expect(Localized.text("Phone's language", korean: true) == "휴대폰 언어")
    }

    @Test func datesFollowTheLanguageAndKeepThePhonesRegion() {
        let language = AppLanguage()
        #expect(language.locale(phone: Locale(identifier: "en_SG")).identifier == "en_SG")
        #expect(language.locale(phone: Locale(identifier: "ko_KR")).identifier == "en_KR")
        language.isKorean = true
        #expect(language.locale(phone: Locale(identifier: "ko_KR")).identifier == "ko_KR")
        #expect(language.locale(phone: Locale(identifier: "en_US")).identifier == "ko_US")
    }

    // MARK: - Text

    @Test func textIsEnglishUntilKoreanIsAskedFor() {
        #expect(Localized.text("Home", korean: false) == "Home")
        #expect(Localized.text("Home", korean: true) == "홈")
        // Nothing in Korean for it: the English shows, rather than nothing.
        #expect(Localized.text("Zxqv", korean: true) == "Zxqv")
    }

    @Test func valuesGoWhereTheSentencePutsThem() {
        #expect(Localized.fill("Saved to %@", ["Music"]) == "Saved to Music")
        #expect(Localized.fill("%@ h %@ min", [1, 5]) == "1 h 5 min")
        // Korean turns the order round where it has to.
        #expect(Localized.fill("%2$@ before %1$@", ["a", "b"]) == "b before a")
        // A percent sign that isn't a place for a value stays.
        #expect(Localized.fill("Downloading · %@%", [40]) == "Downloading · 40%")
        #expect(Localized.fill("100% done", []) == "100% done")
        // More places than values: the extra ones are left empty, nothing crashes.
        #expect(Localized.fill("%@ and %@", ["one"]) == "one and ")
        #expect(Localized.text("Added to %@. Following %@ too", korean: true, ["Music", "NASA"])
                == "Music에 추가했습니다. NASA 채널도 팔로우했습니다")
    }

    @Test func countsAndTimesInKorean() {
        #expect(Format.count(1, "video", korean: true) == "동영상 1개")
        #expect(Format.count(3, "channel", korean: true) == "채널 3개")
        #expect(Format.count(3, "video", korean: false) == "3 videos")
        #expect(Format.minutes(seconds: 30, korean: true) == "1분 미만")
        #expect(Format.minutes(seconds: 42 * 60, korean: true) == "42분")
        #expect(Format.minutes(seconds: 65 * 60, korean: true) == "1시간 5분")
        #expect(Format.minutes(seconds: 65 * 60, korean: false) == "1 h 5 min")
        // As YouTube writes them in Korean.
        #expect(Format.shortCount(950, korean: true) == "950")
        #expect(Format.shortCount(1_200, korean: true) == "1.2천")
        #expect(Format.shortCount(34_000, korean: true) == "3.4만")
        #expect(Format.shortCount(1_500_000, korean: true) == "150만")
        #expect(Format.shortCount(150_000_000, korean: true) == "1.5억")
        #expect(Format.shortCount(9_100_000_000, korean: true) == "91억")
        #expect(Format.shortCount(1_500_000, korean: false) == "1.5M")
        for noun in Format.countedNouns { #expect(Korean.text[noun] != nil, "no Korean for the counted noun “\(noun)”") }
    }

    @Test func aKoreanSentenceTakesAsManyValuesAsItsEnglish() {
        for (english, korean) in Korean.text {
            #expect(SwiftText.places(in: english) == SwiftText.places(in: korean), "“\(english)” and “\(korean)” take different numbers of values")
            #expect(!korean.isEmpty)
        }
    }

    // MARK: - Nothing on screen is left in English

    /// Reads the app's sources: every text written for the screen goes through `tr` (or
    /// `Localized.text`) with its English as it stands, and that English has Korean. Text that
    /// isn't for the screen (logs, YouTube's own words to look for, file names) is listed in
    /// `SwiftText`: add a new one there, or translate it.
    @Test func everyTextOnScreenHasKorean() throws {
        let ios = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        var used = Set<String>()
        var problems: [String] = []
        var files = 0
        for folder in ["Stow", "StowKit/Sources"] {
            let root = ios.appending(path: folder)
            let all = FileManager.default.enumerator(at: root, includingPropertiesForKeys: nil)?.compactMap { $0 as? URL } ?? []
            for url in all.sorted(by: { $0.path < $1.path }) where url.pathExtension == "swift" {
                files += 1
                let path = String(url.path.dropFirst(ios.path.count + 1))
                let source = try String(contentsOf: url, encoding: .utf8)
                if path.hasSuffix("Localization/Korean.swift") { continue }
                for literal in SwiftText.literals(in: source) {
                    let place = "\(path):\(literal.line)"
                    if literal.isLookedUp {
                        if literal.hasValuesInside {
                            problems.append("\(place): \(literal.source) is looked up with a value written into it; use %@ and pass the value")
                        } else if Korean.text[literal.text] == nil {
                            problems.append("\(place): no Korean for \(literal.source)")
                        }
                        used.insert(literal.text)
                    } else if SwiftText.isForTheScreen(literal, path: path) {
                        problems.append("\(place): \(literal.source) looks like text for the screen but isn't looked up with tr(…)")
                    }
                }
                for line in SwiftText.lookupsWithoutTheirText(in: source) {
                    problems.append("\(path):\(line): tr(…) is called with something other than the text itself, so its Korean can't be checked")
                }
                for noun in SwiftText.countedNouns(in: source) where !Format.countedNouns.contains(noun) {
                    problems.append("\(path): Format.count counts “\(noun)”, which isn't in Format.countedNouns")
                }
            }
        }
        // The sources were really read (a moved test folder would find nothing and pass).
        #expect(files > 80)
        #expect(used.count > 400)
        for english in Korean.text.keys.sorted() where !used.contains(english) && !Format.countedNouns.contains(english) {
            problems.append("Korean.text has “\(english)”, which nothing looks up any more")
        }
        #expect(problems.isEmpty, "\(problems.count) problems:\n\(problems.joined(separator: "\n"))")
    }

    @Test func theScannerTellsScreenTextFromTheRest() {
        let source = """
        // "A comment's words" aren't text.
        let a = Text(tr("Play next"))
        let b = Text("Not looked up")
        log.info("Reading \\(feed, privacy: .public)")
        let c = tr("Saved to %@", name)
        let d = Image(systemName: "play.fill")
        let e = "\\(count) selected"
        let f = tr("Hello \\(name)")
        """
        let found = SwiftText.literals(in: source)
        #expect(found.map(\.text) == ["Play next", "Not looked up", "Reading \u{0}", "Saved to %@", "play.fill", "\u{0} selected", "Hello \u{0}"])
        #expect(found.map(\.isLookedUp) == [true, false, false, true, false, false, true])
        #expect(found.map { SwiftText.isForTheScreen($0, path: "Stow/UI/Some.swift") } == [true, true, false, true, false, true, true])
        // Outside the screens' folder: sentences, labels, and words around a number.
        #expect(SwiftText.isForTheScreen(found[5], path: "StowKit/Sources/StowKit/Some.swift"))
        #expect(!SwiftText.isForTheScreen(found[4], path: "StowKit/Sources/StowKit/Some.swift"))
        #expect(found[6].hasValuesInside && !found[3].hasValuesInside)
        #expect(found[2].line == 4)
        #expect(SwiftText.countedNouns(in: #"Format.count(items.count, "video")"#) == ["video"])
        #expect(SwiftText.lookupsWithoutTheirText(in: "let a = tr(\"Play\")\nlet b = tr(name)\n/// `tr(x)` in a comment\nlet c = str(name)") == [2])
    }
}

/// A reader of Swift sources, just enough to find their string literals.
enum SwiftText {
    struct Literal {
        /// As written, quotes and all.
        var source: String
        /// Its text, with U+0000 where a value is written into it.
        var text: String
        var line: Int
        /// What comes before it on its line.
        var before: String
        /// The first thing handed to `tr(` or `Localized.text(`.
        var isLookedUp: Bool
        var hasValuesInside: Bool { text.contains("\u{0}") }
    }

    /// Files that write nothing on screen: parsers, requests, the self-test's own report, sample data.
    static let notForTheScreen = [
        "Stow/App/YtDlpSelfTest.swift", "Stow/YtDlp/FakeYtDlp.swift", "Stow/YtDlp/PythonRuntime.swift", "Stow/YtDlp/MediaMerger.swift",
        "Sync/DemoData.swift", "Sync/DirectStream.swift", "Sync/YouTubeTool.swift", "MacHandover/MacHandover.swift",
        "Standalone/SubscriptionsImport.swift", "Standalone/SubscriptionsParser.swift", "Standalone/RSSFeed.swift",
        "Standalone/ChannelPageParser.swift", "Standalone/AccountFeedPage.swift", "Models/JSON.swift", "Store/LocalStore.swift",
    ]

    /// Literals that read like text but aren't the app's words: names that stay as they are, and
    /// values of other kinds.
    static let notWords: Set<String> = [
        // The language row names itself in both languages, and each language in its own.
        "Language · 언어", "English",
        // Sizes stay as they are.
        "%.1f GB", "%.0f MB", "\u{0} KB",
        // A browser's name for itself, and a header's.
        "Version/\u{0}.\u{0} Mobile/15E148 Safari/604.1", "Stow-iOS/\u{0}", "Apple", "Cookie", "Origin", "Accept", "Authorization",
    ]

    /// What comes before a literal that isn't for the screen: logs, names of pictures and keys,
    /// words to compare with.
    nonisolated(unsafe) private static let otherUses = try! Regex(#"(\blog\.\w+\(|\.(info|warning|debug|error|notice)\(|category:\s*|subsystem:\s*|\bprint\(|hasPrefix\(|hasSuffix\(|[cC]ontains\(|range\(of:\s*|==\s*|!=\s*|\bcase\s+|forKey:\s*|systemImage:\s*|systemName:\s*|identifier:\s*|withName:\s*|forHTTPHeaderField:\s*|case\s+\w+\s*=\s*|Notification\.Name\(|fatalError\(|forResource:\s*|ofType:\s*|Storage\(\s*|key:\s*|\w\[\s*|path:\s*|string:\s*|static let \w+ = |URL\(string:\s*|Format\.count\([^"]*,\s*)$"#)

    /// Whether a literal that isn't looked up should have been. In the screens' folder: anything
    /// with a word and a space, or a capitalised word. Elsewhere: what starts like a sentence.
    static func isForTheScreen(_ literal: Literal, path: String) -> Bool {
        if literal.isLookedUp { return true }
        if notForTheScreen.contains(where: path.hasSuffix) || notWords.contains(literal.text) { return false }
        if literal.source.contains("privacy:") || literal.before.contains(otherUses) { return false }
        let text = literal.text.replacingOccurrences(of: "\u{0}", with: " ")
        guard !text.contains("://"), text.contains(/[A-Za-z]{2,}/) else { return false }
        let trimmed = text.trimmingCharacters(in: CharacterSet(charactersIn: " “\"(·-—…•<⋯›"))
        let startsLikeText = trimmed.contains(/^[A-Z][a-z]/)
        let hasSpace = text.trimmingCharacters(in: .whitespaces).contains(" ") || (literal.hasValuesInside && text.contains(" "))
        if path.hasPrefix("Stow/UI/") {
            // A lone capitalised word ("Save"), or words with a space ("1 day", "… selected").
            return hasSpace || trimmed.contains(/^[A-Z][a-z]+$/)
        }
        // Elsewhere: a sentence or a label ("Channel not found"), or words around a number
        // ("1 view", "… views").
        if startsLikeText { return hasSpace || trimmed.contains(/^[A-Z][a-z]+$/) }
        return literal.text.contains(" ") && (literal.hasValuesInside || trimmed.contains(/^[0-9]/)) && text.contains(/[a-z]{3,}/)
    }

    /// The lines where `tr(` isn't followed by a string literal (its own declaration aside).
    static func lookupsWithoutTheirText(in source: String) -> [Int] {
        source.split(separator: "\n", omittingEmptySubsequences: false).enumerated().compactMap { index, line in
            let code = line.trimmingCharacters(in: .whitespaces)
            guard !code.hasPrefix("//"), !code.contains("func tr(") else { return nil }
            return code.contains(/(^|[^A-Za-z0-9_.`])tr\([^"]/) ? index + 1 : nil
        }
    }

    /// `"video"` from `Format.count(n, "video")`.
    static func countedNouns(in source: String) -> [String] {
        source.matches(of: /Format\.count\([^"\n]*, "([a-z ]+)"/).map { String($0.1) }
    }

    /// Every string literal of `source`, in order. Comments and raw strings (`#"…"#`: patterns) are passed over.
    static func literals(in source: String) -> [Literal] {
        let characters = Array(source)
        var found: [Literal] = []
        var index = 0
        var line = 1
        var lineStart = 0

        func starts(_ prefix: String, at position: Int) -> Bool {
            let wanted = Array(prefix)
            guard position + wanted.count <= characters.count else { return false }
            return Array(characters[position..<position + wanted.count]) == wanted
        }
        func advance(_ count: Int = 1) {
            for _ in 0..<count where index < characters.count {
                if characters[index] == "\n" { line += 1; lineStart = index + 1 }
                index += 1
            }
        }
        /// From an opening parenthesis to the one that closes it, strings inside included.
        func skipParentheses() {
            var depth = 0
            while index < characters.count {
                let character = characters[index]
                if character == "\"" {
                    advance()
                    while index < characters.count, characters[index] != "\"" {
                        if characters[index] == "\\", starts("\\(", at: index) { advance(); skipParentheses() }
                        else if characters[index] == "\\" { advance(2) }
                        else { advance() }
                    }
                    advance()
                    continue
                }
                if character == "(" { depth += 1 }
                if character == ")" {
                    depth -= 1
                    if depth == 0 { advance(); return }
                }
                advance()
            }
        }

        while index < characters.count {
            if starts("//", at: index) {
                while index < characters.count, characters[index] != "\n" { advance() }
                continue
            }
            if starts("/*", at: index) {
                advance(2)
                while index < characters.count, !starts("*/", at: index) { advance() }
                advance(2)
                continue
            }
            if characters[index] == "#", index + 1 < characters.count, characters[index + 1] == "\"" || characters[index + 1] == "#" {
                // A raw string: up to its closing quote and as many hashes.
                var hashes = 0
                while index < characters.count, characters[index] == "#" { hashes += 1; advance() }
                guard index < characters.count, characters[index] == "\"" else { continue }
                let closing = "\"" + String(repeating: "#", count: hashes)
                advance()
                while index < characters.count, !starts(closing, at: index) { advance() }
                advance(closing.count)
                continue
            }
            guard characters[index] == "\"" else { advance(); continue }
            let start = index
            let startLine = line
            let before = String(characters[lineStart..<start])
            let multiline = starts("\"\"\"", at: index)
            let closing = multiline ? "\"\"\"" : "\""
            advance(closing.count)
            var text = ""
            while index < characters.count, !starts(closing, at: index) {
                if starts("\\(", at: index) {
                    advance()
                    skipParentheses()
                    text.append("\u{0}")
                } else if characters[index] == "\\", index + 1 < characters.count {
                    // What the escape stands for, as the running app has it.
                    switch characters[index + 1] {
                    case "n": text.append("\n")
                    case "t": text.append("\t")
                    default: text.append(characters[index + 1])
                    }
                    advance(2)
                } else {
                    text.append(characters[index])
                    advance()
                }
            }
            advance(closing.count)
            let trimmedBefore = before.trimmingCharacters(in: .whitespaces)
            let lookedUp = trimmedBefore.hasSuffix("Localized.text(")
                || (trimmedBefore.hasSuffix("tr(") && !(trimmedBefore.dropLast(3).last.map { $0.isLetter || $0.isNumber || $0 == "_" } ?? false))
            found.append(Literal(source: String(characters[start..<min(index, characters.count)]), text: text, line: startLine,
                                 before: before, isLookedUp: lookedUp))
        }
        return found
    }

    /// How many values a text takes: its `%@`, `%1$@`…
    static func places(in text: String) -> Int {
        text.matches(of: /%(\d+\$)?@/).count
    }
}
