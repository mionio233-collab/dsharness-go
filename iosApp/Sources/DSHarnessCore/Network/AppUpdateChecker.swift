import Foundation

public struct AppReleaseInfo: Sendable, Equatable {
    public let tagName: String
    public let version: String
    public let title: String
    public let notes: String
    public let htmlURL: URL
    public let isUpdateAvailable: Bool

    public init(tagName: String, version: String, title: String, notes: String, htmlURL: URL, isUpdateAvailable: Bool) {
        self.tagName = tagName
        self.version = version
        self.title = title
        self.notes = notes
        self.htmlURL = htmlURL
        self.isUpdateAvailable = isUpdateAvailable
    }
}

public enum AppUpdateChecker {
    public static let defaultRepo = "mionio233-collab/dsharness-go"
    public static let officialSiteURL = URL(string: "https://dsharnessgo.top/")!
    public static let privacyPolicyURL = URL(string: "https://dsharnessgo.top/privacy.html")!
    public static let supportURL = URL(string: "https://dsharnessgo.top/support.html")!

    public static func compareVersions(_ lhs: String, _ rhs: String) -> ComparisonResult {
        let a = lhs.trimmingCharacters(in: CharacterSet(charactersIn: "vV ")).split(separator: ".").map { Int($0) ?? 0 }
        let b = rhs.trimmingCharacters(in: CharacterSet(charactersIn: "vV ")).split(separator: ".").map { Int($0) ?? 0 }
        let count = max(a.count, b.count)
        for i in 0..<count {
            let av = i < a.count ? a[i] : 0
            let bv = i < b.count ? b[i] : 0
            if av < bv { return .orderedAscending }
            if av > bv { return .orderedDescending }
        }
        return .orderedSame
    }

    public static func checkLatest(
        repo: String = defaultRepo,
        currentVersion: String = "1.2.0",
        session: URLSession = .shared
    ) async throws -> AppReleaseInfo {
        let cleanRepo = repo.trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
        guard let url = URL(string: "https://api.github.com/repos/\(cleanRepo)/releases/latest") else {
            throw URLError(.badURL)
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.setValue("DSHarnessGo-iOS/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        struct GitHubRelease: Decodable {
            let tag_name: String
            let name: String?
            let body: String?
            let html_url: String
        }
        let rel = try JSONDecoder().decode(GitHubRelease.self, from: data)
        let normalized = rel.tag_name.trimmingCharacters(in: CharacterSet(charactersIn: "vV "))
        let newer = compareVersions(currentVersion, normalized) == .orderedAscending
        return AppReleaseInfo(
            tagName: rel.tag_name,
            version: normalized,
            title: rel.name ?? rel.tag_name,
            notes: rel.body ?? "",
            htmlURL: URL(string: rel.html_url) ?? URL(string: "https://github.com/\(cleanRepo)/releases")!,
            isUpdateAvailable: newer
        )
    }
}
