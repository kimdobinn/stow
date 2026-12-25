import Foundation
import Observation

/// Settings › Language: the phone's own, or one of the two the app is written in.
public enum LanguageChoice: String, CaseIterable, Sendable, Identifiable {
    case system, en, ko

    public var id: String { rawValue }

    /// Each language in its own words, so it can be found from the other one.
    public var label: String {
        switch self {
        case .system: tr("Phone's language")
        case .en: "English"
        case .ko: "한국어"
        }
    }

    /// Whether the app shows Korean. Following the phone, that's when Korean is the first of
    /// `phoneLanguages` (the phone's list, most wanted first); anything else gets English.
    public func isKorean(phoneLanguages: [String]) -> Bool {
        switch self {
        case .en: false
        case .ko: true
        case .system: phoneLanguages.first?.lowercased().hasPrefix("ko") == true
        }
    }

    /// The phone's languages, most wanted first. Not the app's own list: Settings › Language
    /// writes that one (see `appleLanguages`), so that iOS's own words follow the choice too.
    public static var phoneLanguages: [String] {
        let global = UserDefaults.standard.persistentDomain(forName: UserDefaults.globalDomain)?["AppleLanguages"] as? [String]
        return global ?? Locale.preferredLanguages
    }

    /// What to keep under "AppleLanguages" in the app's defaults, so the words iOS itself puts on
    /// screen (Cancel in a search field, the share sheet) are in the chosen language from the next
    /// launch. Nil: nothing of the app's own, so the phone's list counts.
    public var appleLanguages: [String]? {
        switch self {
        case .system: nil
        case .en: ["en"]
        case .ko: ["ko"]
        }
    }
}

/// The language the app's own text is in, now. `tr` reads it, so a SwiftUI view that calls `tr`
/// while drawing is drawn again when it changes: the language switches without a restart.
public final class AppLanguage: Observable, @unchecked Sendable {
    public static let shared = AppLanguage()

    private let registrar = ObservationRegistrar()
    private let lock = NSLock()
    private var korean = false

    /// English until told otherwise (the app sets it from Settings at launch).
    public var isKorean: Bool {
        get {
            registrar.access(self, keyPath: \.isKorean)
            lock.lock(); defer { lock.unlock() }
            return korean
        }
        set {
            lock.lock()
            let changes = korean != newValue
            lock.unlock()
            guard changes else { return }
            registrar.withMutation(of: self, keyPath: \.isKorean) {
                lock.lock(); korean = newValue; lock.unlock()
            }
        }
    }

    /// Follows `choice` on this phone.
    public func apply(_ choice: LanguageChoice, phoneLanguages: [String] = LanguageChoice.phoneLanguages) {
        isKorean = choice.isKorean(phoneLanguages: phoneLanguages)
    }

    /// For the dates and numbers the system writes out: the phone's own formats when its language
    /// is the one showing, else that language with the phone's region.
    public var locale: Locale { locale(phone: .current) }

    func locale(phone: Locale) -> Locale {
        let code = isKorean ? "ko" : "en"
        if phone.language.languageCode?.identifier == code { return phone }
        return Locale(identifier: code + "_" + (phone.region?.identifier ?? (isKorean ? "KR" : "US")))
    }
}

/// The app's own text in the language picked: `english` itself, or its Korean from `Korean.text`
/// (English again where there's none). `%@` in the text takes the next of `values`, `%1$@` the
/// first, `%2$@` the second (for a Korean sentence that turns the order round). Everything the app
/// writes on screen goes through here; `LocalizationTests` fails for text that doesn't.
public func tr(_ english: String, _ values: Any...) -> String {
    Localized.text(english, korean: AppLanguage.shared.isKorean, values)
}

public enum Localized {
    /// `tr` for a language given, whatever the app shows now.
    public static func text(_ english: String, korean: Bool, _ values: [Any] = []) -> String {
        let text = korean ? (Korean.text[english] ?? english) : english
        return values.isEmpty ? text : fill(text, values)
    }

    /// Puts `values` in for `%@` (in order) and `%1$@`, `%2$@`… (by number). Any other `%` stays.
    public static func fill(_ text: String, _ values: [Any]) -> String {
        var result = ""
        var next = 0
        var rest = Substring(text)
        while let percent = rest.firstIndex(of: "%") {
            result += rest[..<percent]
            let after = rest[rest.index(after: percent)...]
            if after.hasPrefix("@") {
                if next < values.count { result += "\(values[next])" }
                next += 1
                rest = after.dropFirst()
            } else if let dollar = after.firstIndex(of: "$"), let number = Int(after[..<dollar]),
                      after[after.index(after: dollar)...].hasPrefix("@") {
                if (1...values.count).contains(number) { result += "\(values[number - 1])" }
                rest = after[after.index(after: dollar)...].dropFirst()
            } else {
                result += "%"
                rest = after
            }
        }
        return result + rest
    }
}
