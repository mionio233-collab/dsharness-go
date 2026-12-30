import Foundation

// MARK: - Deep Link Route & Parser (`dsharnessgo://...`)

public enum DshDeepLinkRoute: Equatable, Sendable {
    case chat(prompt: String?)
    case newChat
    case theme
    case plugins
    case files
    case automation
    case settings
    case desktopConnect
}

public enum DshDeepLinkRouter {
    public static let scheme = "dsharnessgo"

    /// Parses registered `dsharnessgo://` deep links (e.g. App Store In-App Events, widgets, or external links).
    /// Returns `nil` for non-`dsharnessgo` schemes so unrelated URLs are ignored safely.
    public static func parse(_ url: URL) -> DshDeepLinkRoute? {
        guard url.scheme?.lowercased() == scheme else { return nil }
        let host = url.host?.lowercased() ?? ""
        let pathParts = url.pathComponents
            .filter { $0 != "/" }
            .map { $0.lowercased() }

        let components = URLComponents(url: url, resolvingAgainstBaseURL: false)
        let rawPrompt = components?.queryItems?.first(where: { $0.name.lowercased() == "prompt" })?.value
        let prompt = rawPrompt?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanPrompt = (prompt?.isEmpty == false) ? prompt : nil

        switch host {
        case "new", "new-chat":
            return .newChat
        case "themes", "theme":
            return .theme
        case "plugins":
            return .plugins
        case "files", "workspace":
            return .files
        case "automation", "automations":
            return .automation
        case "settings":
            return .settings
        case "desktop", "connect":
            return .desktopConnect
        case "event":
            switch pathParts.first ?? "" {
            case "liquid-glass", "themes", "theme":
                return .theme
            case "plugins":
                return .plugins
            case "workspace", "files":
                return .files
            default:
                return .chat(prompt: cleanPrompt)
            }
        default:
            return .chat(prompt: cleanPrompt)
        }
    }
}
