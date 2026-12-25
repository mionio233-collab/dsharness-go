import CryptoKit
import Foundation

public struct MarketplaceCatalogEntry: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let version: Int?
    public let author: String
    public let description: String?
    public let minAppVersion: Int?
    public let schemaVersion: Int?
    public let categories: [String]?
    public let capabilities: [String]?
    public let url: String?
    public let sha256: String?
    public let packAsset: String?
    public let supportsDesktopOverlay: Bool?
}

public struct MarketplaceCatalogDocument: Codable, Sendable, Equatable {
    public let schemaVersion: Int?
    public let updatedAt: String?
    public let plugins: [MarketplaceCatalogEntry]
}

public enum GoPluginMarketplace {
    public static let officialCatalogURL = URL(string: "https://raw.githubusercontent.com/mionio233-collab/dsh-go-plugins/main/dsh-go-catalog.json")!
    public static let cdnCatalogURL = URL(string: "https://cdn.jsdelivr.net/gh/mionio233-collab/dsh-go-plugins@main/dsh-go-catalog.json")!

    public static func fetchCatalog(from url: URL = officialCatalogURL, session: URLSession = .shared) async throws -> MarketplaceCatalogDocument {
        let candidates: [URL] = url == officialCatalogURL ? [officialCatalogURL, cdnCatalogURL] : [url]
        var lastError: Error = URLError(.badServerResponse)
        for candidate in candidates {
            do {
                var req = URLRequest(url: candidate)
                req.timeoutInterval = 10
                req.cachePolicy = .reloadIgnoringLocalCacheData
                let (data, response) = try await session.data(for: req)
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                    throw URLError(.badServerResponse)
                }
                return try JSONDecoder().decode(MarketplaceCatalogDocument.self, from: data)
            } catch {
                lastError = error
            }
        }
        throw lastError
    }

    public static func downloadPlugin(
        from urlString: String,
        expectedSHA256: String? = nil,
        session: URLSession = .shared
    ) async throws -> GoPlugin {
        guard let originalURL = URL(string: urlString), originalURL.scheme == "https" else {
            throw GoPluginValidationError.message("插件下载地址必须为 HTTPS")
        }
        var candidates: [URL] = [originalURL]
        if let cdn = jsDelivrMirror(for: originalURL) {
            candidates.append(cdn)
        }

        var lastError: Error = URLError(.badServerResponse)
        for candidate in candidates {
            do {
                var req = URLRequest(url: candidate)
                req.timeoutInterval = 12
                let (data, response) = try await session.data(for: req)
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                    throw URLError(.badServerResponse)
                }
                if let expected = expectedSHA256?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !expected.isEmpty {
                    let actual = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
                    guard actual == expected else {
                        throw GoPluginValidationError.message("插件包 SHA-256 校验未通过，已拦截安装")
                    }
                }
                guard let text = String(data: data, encoding: .utf8) else {
                    throw GoPluginValidationError.message("插件文件编码无效")
                }
                return try GoPluginCodec.decode(text)
            } catch {
                lastError = error
            }
        }
        throw lastError
    }

    private static func jsDelivrMirror(for url: URL) -> URL? {
        guard url.host == "raw.githubusercontent.com" else { return nil }
        let parts = url.pathComponents.filter { $0 != "/" }
        guard parts.count >= 4 else { return nil }
        let owner = parts[0]
        let repo = parts[1]
        let ref = parts[2]
        let rest = parts.dropFirst(3).joined(separator: "/")
        return URL(string: "https://cdn.jsdelivr.net/gh/\(owner)/\(repo)@\(ref)/\(rest)")
    }
}
