import Foundation

/// Resolved concrete UI language (7 built-in languages).
public enum ResolvedLanguage: String, CaseIterable, Sendable, Equatable {
    case zhHans = "zh-Hans"
    case zhHant = "zh-Hant"
    case en
    case ja
    case ko
    case es
    case fr
}

/// Live 7-language localization engine bound to `AppLanguagePreference`,
/// matching Android `AppLocale.kt` so switching language immediately updates UI copy without restart.
///
/// Supported languages:
/// - Simplified Chinese (`zh-Hans`)
/// - Traditional Chinese (`zh-Hant`)
/// - English (`en`)
/// - Japanese (`ja`)
/// - Korean (`ko`)
/// - Spanish (`es`)
/// - French (`fr`)
public enum L10n {
    public static func resolve(
        _ pref: AppLanguagePreference,
        preferredLanguages: [String] = Locale.preferredLanguages
    ) -> ResolvedLanguage {
        switch pref {
        case .zhHans: return .zhHans
        case .zhHant: return .zhHant
        case .en: return .en
        case .ja: return .ja
        case .ko: return .ko
        case .es: return .es
        case .fr: return .fr
        case .system:
            for raw in preferredLanguages {
                let lower = raw.lowercased()
                if lower.hasPrefix("zh-hant") || lower.hasPrefix("zh-tw") || lower.hasPrefix("zh-hk") || lower.hasPrefix("zh-mo") {
                    return .zhHant
                }
                if lower.hasPrefix("zh") {
                    return .zhHans
                }
                if lower.hasPrefix("ja") {
                    return .ja
                }
                if lower.hasPrefix("ko") {
                    return .ko
                }
                if lower.hasPrefix("es") {
                    return .es
                }
                if lower.hasPrefix("fr") {
                    return .fr
                }
                if lower.hasPrefix("en") {
                    return .en
                }
            }
            return .en
        }
    }

    public static func isEnglish(_ pref: AppLanguagePreference) -> Bool {
        resolve(pref) == .en
    }

    public static func t(_ zh: String, lang: AppLanguagePreference) -> String {
        let resolved = resolve(lang)
        switch resolved {
        case .zhHans:
            return zh
        case .zhHant:
            return LocalizationTables.zhHant[zh] ?? zh
        case .en:
            return LocalizationTables.en[zh] ?? zh
        case .ja:
            return LocalizationTables.ja[zh] ?? LocalizationTables.en[zh] ?? zh
        case .ko:
            return LocalizationTables.ko[zh] ?? LocalizationTables.en[zh] ?? zh
        case .es:
            return LocalizationTables.es[zh] ?? LocalizationTables.en[zh] ?? zh
        case .fr:
            return LocalizationTables.fr[zh] ?? LocalizationTables.en[zh] ?? zh
        }
    }

    /// All canonical Simplified Chinese lookup keys (useful for parity unit tests).
    public static var allKeys: [String] {
        Array(LocalizationTables.en.keys).sorted()
    }
}
