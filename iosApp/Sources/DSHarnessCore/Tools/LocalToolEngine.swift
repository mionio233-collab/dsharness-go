import Foundation
#if canImport(PDFKit)
import PDFKit
#endif
#if canImport(ImageIO)
import ImageIO
#endif
#if canImport(Compression)
import Compression
#endif

public enum LocationPrivacyLevel: String, Codable, Sendable, Equatable {
    case off, city, precise
}

public enum NativeToolCapability: String, Codable, Sendable, Equatable {
    case locationAndWeather, deviceStatus, calendarAndReminders, systemActions, contacts, clipboard
    // 预留 .health，待单独审核。
}

public enum NativeSystemAction: String, Codable, Sendable, CaseIterable {
    case event = "create_calendar_event"
    case reminder = "create_reminder"
    case navigate = "navigate_maps"
    case share = "share_text"
    case shortcut = "run_shortcut"

    public var capability: NativeToolCapability {
        switch self {
        case .event, .reminder: .calendarAndReminders
        case .navigate, .share, .shortcut: .systemActions
        }
    }
}

public struct NativeCapabilitySettings: Codable, Sendable, Equatable {
    public var locationAndWeather = true
    public var locationPrivacy: LocationPrivacyLevel = .city
    public var deviceStatus = true
    public var calendarAndReminders = true
    public var systemActions = true
    public var contacts = false
    public var clipboard = false

    public init() {}

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        locationAndWeather = try c.decodeIfPresent(Bool.self, forKey: .locationAndWeather) ?? locationAndWeather
        locationPrivacy = try c.decodeIfPresent(LocationPrivacyLevel.self, forKey: .locationPrivacy) ?? locationPrivacy
        deviceStatus = try c.decodeIfPresent(Bool.self, forKey: .deviceStatus) ?? deviceStatus
        calendarAndReminders = try c.decodeIfPresent(Bool.self, forKey: .calendarAndReminders) ?? calendarAndReminders
        systemActions = try c.decodeIfPresent(Bool.self, forKey: .systemActions) ?? systemActions
        contacts = try c.decodeIfPresent(Bool.self, forKey: .contacts) ?? contacts
        clipboard = try c.decodeIfPresent(Bool.self, forKey: .clipboard) ?? clipboard
    }

    public var deviceLocationPrivacy: LocationPrivacyLevel { locationAndWeather ? locationPrivacy : .off }
    public var allowsDeviceLocation: Bool { deviceLocationPrivacy != .off }

    public struct LocationPayload: Codable, Sendable, Equatable {
        public let country: String?
        public let region: String
        public let city: String
        public let district: String?
        public let street: String?
        public let latitude: Double?
        public let longitude: Double?
    }

    public func redactedLocationPayload(_ hint: LiveWeatherService.DeviceLocationHint) -> LocationPayload? {
        guard allowsDeviceLocation else { return nil }
        let precise = locationPrivacy == .precise
        return LocationPayload(country: hint.country, region: hint.region, city: hint.city, district: hint.district,
                               street: precise ? hint.street : nil, latitude: precise ? hint.latitude : nil,
                               longitude: precise ? hint.longitude : nil)
    }

    public func enabledActions(allowNavigation: Bool) -> [NativeSystemAction] {
        NativeSystemAction.allCases.filter { action in
            if action == .navigate && !allowNavigation { return false }
            return action.capability == .calendarAndReminders ? calendarAndReminders : systemActions
        }
    }

    public func allows(_ tool: NativeTool, mode: ChatTaskMode, allowWrite: Bool) -> Bool {
        switch tool {
        case .places: return locationAndWeather
        case .location: return mode != .workspace && allowsDeviceLocation
        case .weather: return mode != .workspace && locationAndWeather
        case .status: return mode != .workspace && deviceStatus
        case .events, .reminders: return mode.allowsSystemActions && calendarAndReminders
        case .contacts: return mode.allowsSystemActions && contacts
        case .readClipboard: return mode.allowsSystemActions && clipboard
        case .writeClipboard: return mode.allowsSystemActions && clipboard && allowWrite
        case .action: return mode.allowsSystemActions && (calendarAndReminders || systemActions)
        }
    }
}

public enum NativeTool: String, Sendable, Codable, CaseIterable {
    case location = "get_current_location"
    case weather = "get_weather"
    case places = "search_places"
    case status = "get_device_status"
    case events = "read_calendar_events"
    case reminders = "read_reminders"
    case contacts = "search_contacts"
    case readClipboard = "read_clipboard"
    case writeClipboard = "write_clipboard"
    case action = "ios_system_action"
}

/// 仅在模型调用边界解析 JSON，审批和执行共用同一份已校验参数。
public enum ParsedNativeToolArgs: Sendable {
    case location, status, readClipboard
    case weather(city: String?, tomorrow: Bool)
    case events(start: Date, end: Date)
    case reminders(includeCompleted: Bool)
    case contacts(query: String)
    case writeClipboard(text: String)
    case action(NativeSystemAction, title: String, notes: String, date: Date?)
    case places(query: String, location: String?, category: String)

    private struct NativeArguments: Decodable {
        let city: String?
        enum Day: String, Decodable { case today, tomorrow }
        let day: Day?
        let startIso: Date?
        let endIso: Date?
        let daysAhead: Int?
        let includeCompleted: Bool?
        let query: String?
        let text: String?
        let location: String?
        let category: String?
        let action: NativeSystemAction?
        let title: String?
        let isoDate: Date?
        let notes: String?
    }

    private struct InvalidArguments: LocalizedError {
        let errorDescription: String?
        init(_ message: String) { errorDescription = message }
    }

    public init(tool: NativeTool, json: String) throws {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        decoder.dateDecodingStrategy = .iso8601
        // decodeIfPresent 会合并缺省和 null，只有缺省参数可以使用默认值。
        let data = Data(json.utf8)
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              !object.values.contains(where: { $0 is NSNull }),
              let args = try? decoder.decode(NativeArguments.self, from: data) else {
            throw InvalidArguments("工具参数无效，请检查 JSON 对象、字段类型、动作名称、ISO 日期和天气日期。")
        }
        func trimmed(_ value: String?) -> String? {
            guard let text = value?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
            return text
        }
        switch tool {
        case .location: self = .location
        case .status: self = .status
        case .readClipboard: self = .readClipboard
        case .weather: self = .weather(city: trimmed(args.city), tomorrow: args.day == .tomorrow)
        case .reminders: self = .reminders(includeCompleted: args.includeCompleted ?? false)
        case .events:
            let start = args.startIso ?? Date()
            let days = args.daysAhead ?? 7
            guard days > 0, let end = args.endIso ?? Calendar.current.date(byAdding: .day, value: days, to: start),
                  end > start else { throw InvalidArguments("请提供有效的日程起止时间或正整数 days_ahead。") }
            self = .events(start: start, end: end)
        case .contacts:
            guard let query = trimmed(args.query), query.rangeOfCharacter(from: .alphanumerics) != nil else {
                throw InvalidArguments("请在 query 中提供具体联系人姓名关键字。")
            }
            self = .contacts(query: query)
        case .writeClipboard:
            guard let text = args.text, trimmed(text) != nil else { throw InvalidArguments("缺少非空剪贴板文本 text。") }
            self = .writeClipboard(text: text)
        case .action:
            guard let action = args.action, let title = trimmed(args.title) else {
                throw InvalidArguments("缺少有效的 action 与非空 title。")
            }
            self = .action(action, title: title, notes: args.notes ?? "", date: args.isoDate)
        case .places:
            guard let query = trimmed(args.query) else { throw InvalidArguments("请提供非空地点关键词 query。") }
            self = .places(query: query, location: LivePlaceQueryDetector.explicitArea(args.location), category: trimmed(args.category) ?? "")
        }
    }
}

/// 工具提供方只声明能力与执行入口，权限检查由调用端统一完成。
public protocol AgentToolProvider: Sendable {
    associatedtype Descriptor: Sendable
    associatedtype Result: Sendable

    var providerId: String { get }
    var descriptors: [Descriptor] { get }
    func execute(_ call: ToolCallPayload) async throws -> Result
}

public struct ToolCallRecord: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let arguments: String
    public let output: String
    public let succeeded: Bool
    public let durationMs: Int
    public let timestamp: Date

    public init(
        id: String = UUID().uuidString,
        name: String,
        arguments: String,
        output: String,
        succeeded: Bool,
        durationMs: Int,
        timestamp: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.arguments = arguments
        self.output = output
        self.succeeded = succeeded
        self.durationMs = durationMs
        self.timestamp = timestamp
    }
}

public struct TerminalLine: Identifiable, Sendable, Equatable {
    public let id = UUID()
    public let text: String
    public let isError: Bool
    public let isCommand: Bool

    public init(text: String, isError: Bool = false, isCommand: Bool = false) {
        self.text = text
        self.isError = isError
        self.isCommand = isCommand
    }
}

/// Sandboxed local agent tool engine & interactive workspace shell matching Android `LocalTool.kt`.
/// Enforces strict canonical path boundary inside `workspaceRoot` (blocks `..` & symlink escape).
public struct LocalSandboxToolEngine: Sendable {
    public let workspaceRoot: URL

    public init(workspaceRoot: URL) {
        self.workspaceRoot = workspaceRoot
        try? FileManager.default.createDirectory(at: workspaceRoot, withIntermediateDirectories: true)
    }

    public func resolveSafePath(_ relative: String) throws -> URL {
        let base = workspaceRoot.resolvingSymlinksInPath().standardizedFileURL
        var clean = relative.trimmingCharacters(in: .whitespacesAndNewlines)
        while clean.hasPrefix("./") { clean = String(clean.dropFirst(2)) }
        while clean.hasPrefix("/") { clean = String(clean.dropFirst()) }
        if clean.isEmpty || clean == "." {
            return base
        }

        // If the model redundantly prefixes the bound folder name (e.g. "Download" or "Download/file.pdf"
        // when workspaceRoot is already ".../Download"), gracefully map it to the workspace root unless
        // an actual nested subfolder with that same name exists inside the root.
        let rootName = base.lastPathComponent
        let fm = FileManager.default
        if !rootName.isEmpty {
            if clean == rootName, !fm.fileExists(atPath: base.appendingPathComponent(rootName).path) {
                return base
            }
            let prefix = rootName + "/"
            if clean.hasPrefix(prefix) {
                let literalTarget = base.appendingPathComponent(clean)
                let stripped = String(clean.dropFirst(prefix.count))
                let strippedTarget = base.appendingPathComponent(stripped)
                if !fm.fileExists(atPath: literalTarget.path)
                    && (fm.fileExists(atPath: strippedTarget.path) || !fm.fileExists(atPath: base.appendingPathComponent(rootName).path)) {
                    clean = stripped
                    if clean.isEmpty || clean == "." { return base }
                }
            }
        }

        // Resolve symlinks through the deepest existing ancestor so creating nested new subdirectories inside
        // iOS external FileProvider / iCloud Drive folders never trips `/var` vs `/private/var` mismatches.
        let rawTarget = base.appendingPathComponent(clean).standardizedFileURL
        let candidate = try Self.resolveCanonicalURL(rawTarget)
        let basePath = base.path.hasSuffix("/") ? base.path : base.path + "/"
        guard candidate.path == base.path || candidate.path.hasPrefix(basePath) else {
            throw NSError(domain: "DSHSandbox", code: 403, userInfo: [NSLocalizedDescriptionKey: "path escapes sandbox: \(relative)"])
        }
        return candidate
    }

    private func coordinatedContentsOfDirectory(at dir: URL) throws -> [URL] {
        let keys: [URLResourceKey] = [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey]
        if let direct = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: keys, options: [.skipsHiddenFiles]) {
            return direct
        }
        var coordError: NSError?
        var innerError: Error?
        var result: [URL] = []
        let coordinator = NSFileCoordinator()
        coordinator.coordinate(readingItemAt: dir, options: [], error: &coordError) { readableURL in
            do {
                result = try FileManager.default.contentsOfDirectory(at: readableURL, includingPropertiesForKeys: keys, options: [.skipsHiddenFiles])
            } catch {
                innerError = error
            }
        }
        if let innerError { throw innerError }
        if let coordError { throw coordError }
        return result
    }

    private func coordinatedReadData(at file: URL) throws -> Data {
        try? FileManager.default.startDownloadingUbiquitousItem(at: file)
        if let direct = try? Data(contentsOf: file) {
            return direct
        }
        var coordError: NSError?
        var innerError: Error?
        var data = Data()
        let coordinator = NSFileCoordinator()
        coordinator.coordinate(readingItemAt: file, options: [], error: &coordError) { readableURL in
            do {
                data = try Data(contentsOf: readableURL)
            } catch {
                innerError = error
            }
        }
        if let innerError { throw innerError }
        if let coordError { throw coordError }
        return data
    }

    /// Builds a compact live directory manifest (up to depth 2) for system prompt grounding so the AI
    /// always knows exactly which files live inside the bound workspace directory.
    public func buildWorkspaceSummary(maxEntries: Int = 60) -> String {
        var lines: [String] = []
        collectEntries(dir: workspaceRoot, prefix: "", depth: 0, maxDepth: 2, maxEntries: maxEntries, out: &lines)
        if lines.isEmpty {
            return "(directory is currently empty)"
        }
        return lines.joined(separator: "\n")
    }

    private func collectEntries(
        dir: URL,
        prefix: String,
        depth: Int,
        maxDepth: Int,
        maxEntries: Int,
        out: inout [String]
    ) {
        guard out.count < maxEntries else { return }
        guard let items = try? coordinatedContentsOfDirectory(at: dir) else { return }
        let sorted = items.sorted { a, b in
            let ad = (try? a.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
            let bd = (try? b.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
            if ad != bd { return ad }
            return a.lastPathComponent.localizedCaseInsensitiveCompare(b.lastPathComponent) == .orderedAscending
        }
        for u in sorted {
            guard out.count < maxEntries else { break }
            let name = u.lastPathComponent
            if name.hasPrefix(".") { continue }
            let rv = try? u.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey])
            let isDir = rv?.isDirectory == true
            let rel = prefix.isEmpty ? name : "\(prefix)/\(name)"
            if isDir {
                out.append("[dir]  \(rel)/")
                if depth < maxDepth {
                    collectEntries(dir: u, prefix: rel, depth: depth + 1, maxDepth: maxDepth, maxEntries: maxEntries, out: &out)
                }
            } else {
                let size = rv?.fileSize ?? 0
                out.append("[file] \(rel) (\(Self.formatBytes(Int64(size))))")
            }
        }
    }

    private static func formatBytes(_ bytes: Int64) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        if bytes < 1024 * 1024 { return String(format: "%.1f KB", Double(bytes) / 1024.0) }
        return String(format: "%.1f MB", Double(bytes) / (1024.0 * 1024.0))
    }

    private static func resolveCanonicalURL(_ url: URL) throws -> URL {
        let fm = FileManager.default
        var existing = url
        var tail: [String] = []
        var visited = Set<String>()
        while !fm.fileExists(atPath: existing.path) {
            if let link = try? fm.destinationOfSymbolicLink(atPath: existing.path) {
                guard visited.insert(existing.path).inserted, visited.count <= 40 else { throw CocoaError(.fileReadInvalidFileName) }
                existing = URL(fileURLWithPath: link, relativeTo: existing.deletingLastPathComponent()).standardizedFileURL
                continue
            }
            let parent = existing.deletingLastPathComponent()
            if parent.path == existing.path { break }
            tail.append(existing.lastPathComponent)
            existing = parent
        }
        var resolved = existing.resolvingSymlinksInPath().standardizedFileURL
        for comp in tail.reversed() {
            resolved.appendPathComponent(comp)
        }
        return resolved.standardizedFileURL
    }

    /// 普通查询免询问，网络限制另行判断。隐私读取和变更均不列入此集合。
    public static let readOnlyToolNames: Set<String> = [
        "list_files",
        "read_file",
        "search_files",
        "web_search",
        NativeTool.places.rawValue, NativeTool.weather.rawValue, NativeTool.status.rawValue,
    ]

    public static let highRiskToolNames: Set<String> = [
        "delete_file",
    ]

    public static let workspaceMutatingToolNames: Set<String> = [
        "write_file",
        "edit_file",
        "patch_file",
        "append_file",
        "delete_file",
        "move_file",
        "rename_file",
        "mkdir",
        "create_directory",
        "create_office_document",
        "generate_image",
        "generate_music",
        "generate_video",
    ]

    private func isReadOnlyTool(_ name: String, locationPrivacy: LocationPrivacyLevel) -> Bool {
        if name == NativeTool.places.rawValue { return locationPrivacy != .precise }
        return Self.readOnlyToolNames.contains(name) || (name == NativeTool.location.rawValue && locationPrivacy == .city)
    }

    public func requiresUserApproval(toolName: String, permission: LocalPermissionMode, locationPrivacy: LocationPrivacyLevel = .city) -> Bool {
        let normalized = toolName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        switch permission {
        case .readOnly:
            return false // blocked outright by isBlockedByReadOnly
        case .ask:
            return !isReadOnlyTool(normalized, locationPrivacy: locationPrivacy)
        case .auto:
            return Self.highRiskToolNames.contains(normalized)
        case .fullAccess:
            return false
        }
    }

    public func isBlockedByReadOnly(toolName: String, permission: LocalPermissionMode, locationPrivacy: LocationPrivacyLevel = .city) -> Bool {
        guard permission == .readOnly else { return false }
        let normalized = toolName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return !isReadOnlyTool(normalized, locationPrivacy: locationPrivacy)
    }

    public static func terminalCommandRequiresApproval(_ commandLine: String, permission: LocalPermissionMode) -> Bool {
        let cmd = commandLine.trimmingCharacters(in: .whitespacesAndNewlines)
            .split(whereSeparator: { $0.isWhitespace }).first.map { String($0).lowercased() } ?? ""
        let mutating: Set<String> = ["mkdir", "touch", "write", "rm"]
        guard mutating.contains(cmd) else { return false }
        switch permission {
        case .readOnly: return false
        case .ask: return true
        case .auto: return cmd == "rm"
        case .fullAccess: return false
        }
    }

    public func executeTool(name: String, argumentsJSON: String, permission: LocalPermissionMode) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let args = (try? JSONSerialization.jsonObject(with: Data(argumentsJSON.utf8)) as? [String: Any]) ?? [:]
        switch name {
        case "list_files":
            do {
                let rel = (args["path"] as? String) ?? ""
                let dir = try resolveSafePath(rel)
                let isRoot = dir.standardizedFileURL.path == workspaceRoot.resolvingSymlinksInPath().standardizedFileURL.path
                let recursive = (args["recursive"] as? Bool) ?? isRoot
                var lines: [String] = []
                collectEntries(dir: dir, prefix: "", depth: 0, maxDepth: recursive ? 2 : 0, maxEntries: 120, out: &lines)
                if lines.isEmpty { return ("(empty directory)", nil, true) }
                return (lines.joined(separator: "\n"), nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "read_file":
            do {
                let rel = (args["path"] as? String) ?? ""
                let file = try resolveSafePath(rel)
                let output = try readMultiFormatFile(at: file)
                return (String(output.prefix(20_000)), nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "search_files":
            do {
                let query = ((args["query"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let rel = (args["path"] as? String) ?? ""
                guard !query.isEmpty else { return ("error: query is empty", nil, false) }
                let dir = try resolveSafePath(rel)
                let basePath = workspaceRoot.resolvingSymlinksInPath().standardizedFileURL.path
                var hits: [String] = []
                if let enumerator = FileManager.default.enumerator(at: dir, includingPropertiesForKeys: [.isDirectoryKey], options: [.skipsHiddenFiles]) {
                    while let next = enumerator.nextObject() as? URL {
                        guard let resolved = try? Self.resolveCanonicalURL(next),
                              resolved.path.hasPrefix(basePath + "/") else { continue }
                        let isDir = (try? next.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                        if isDir { continue }
                        let relPath = String(resolved.path.dropFirst(basePath.count + 1))
                        if relPath.localizedCaseInsensitiveContains(query) {
                            hits.append("[name] \(relPath)")
                        } else if let text = try? String(contentsOf: next, encoding: .utf8) {
                            for (lineNo, line) in text.components(separatedBy: .newlines).enumerated() {
                                if line.localizedCaseInsensitiveContains(query) {
                                    hits.append("\(relPath):\(lineNo + 1): \(String(line.prefix(120)))")
                                    if hits.count >= 40 { break }
                                }
                            }
                        }
                        if hits.count >= 40 { break }
                    }
                }
                return (hits.isEmpty ? "No matches for '\(query)'" : hits.joined(separator: "\n"), nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "write_file":
            guard permission != .readOnly else {
                return ("error: current permission mode is ReadOnly; switch to Ask/Auto/FullAccess to allow writing files.", nil, false)
            }
            do {
                let rel = (args["path"] as? String) ?? ""
                let content = (args["content"] as? String) ?? ""
                let file = try resolveSafePath(rel)
                try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
                try Data(content.utf8).write(to: file, options: .atomic)
                let delivered = DeliveredFile(
                    name: file.lastPathComponent,
                    relativePath: rel,
                    sizeBytes: Int64(content.utf8.count),
                    localURLString: file.absoluteString,
                    inlineContent: content
                )
                return ("wrote \(content.count) chars to \(rel)", delivered, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "delete_file":
            guard permission != .readOnly else {
                return ("error: ReadOnly mode blocks delete_file.", nil, false)
            }
            do {
                let rel = (args["path"] as? String) ?? ""
                let file = try resolveSafePath(rel)
                guard file.path != workspaceRoot.resolvingSymlinksInPath().path else {
                    return ("error: cannot delete workspace root", nil, false)
                }
                try FileManager.default.removeItem(at: file)
                return ("deleted \(rel)", nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "create_office_document":
            guard permission != .readOnly else {
                return ("error: ReadOnly mode blocks create_office_document.", nil, false)
            }
            return executeCreateOfficeDocument(args: args)

        case "http_get":
            guard permission != .readOnly else {
                return ("error: ReadOnly mode blocks network requests.", nil, false)
            }
            do {
                let urlStr = (args["url"] as? String) ?? ""
                guard let initialURL = URL(string: urlStr), (initialURL.scheme == "https" || initialURL.scheme == "http") else {
                    return ("error: invalid URL (\(urlStr))", nil, false)
                }
                func fetchPage(_ targetURL: URL) async throws -> (Data, HTTPURLResponse) {
                    var req = URLRequest(url: targetURL)
                    req.timeoutInterval = 12
                    req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1", forHTTPHeaderField: "User-Agent")
                    req.setValue("zh-CN,zh;q=0.9,en;q=0.8", forHTTPHeaderField: "Accept-Language")
                    return try await BoundedHTTP.read(req, limit: 512 * 1024, ephemeral: true)
                }
                let (data, resp): (Data, HTTPURLResponse)
                do {
                    (data, resp) = try await fetchPage(initialURL)
                } catch let urlErr as URLError where urlErr.code == .appTransportSecurityRequiresSecureConnection && initialURL.scheme?.lowercased() == "http" {
                    // Auto-upgrade http:// links to https:// when iOS ATS blocks cleartext HTTP
                    var comps = URLComponents(url: initialURL, resolvingAgainstBaseURL: false)
                    comps?.scheme = "https"
                    guard let httpsURL = comps?.url else { throw urlErr }
                    (data, resp) = try await fetchPage(httpsURL)
                }
                let result = Self.httpGetResult(data, response: resp, initialURL: initialURL)
                return (result.output, nil, result.succeeded)
            } catch let urlErr as URLError {
                return ("error: 网络请求失败 [URLError \(urlErr.code.rawValue)] \(urlErr.localizedDescription)", nil, false)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "web_search":
            guard permission != .readOnly else {
                return ("error: ReadOnly mode blocks network search.", nil, false)
            }
            let query: String = {
                for key in ["query", "q", "keywords", "keyword", "search_query", "text"] {
                    if let s = args[key] as? String {
                        let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmed.isEmpty { return trimmed }
                    }
                }
                if let list = args["queries"] as? [String], let first = list.first {
                    return first.trimmingCharacters(in: .whitespacesAndNewlines)
                }
                return ""
            }()
            guard !query.isEmpty else {
                return ("error: query is required", nil, false)
            }
            let requestedCount = (args["count"] as? Int) ?? (args["max_results"] as? Int) ?? 6
            let limit = min(max(requestedCount, 1), 10)
            return await executeWebSearch(query: query, limit: limit)

        default:
            return ("error: unknown tool \(name)", nil, false)
        }
    }

    /// Reads workspace files across plain text (UTF-8/UTF-16/GB18030), PDF, Office XML (`.docx`/`.xlsx`/`.pptx`),
    /// HTML-backed `.doc`, and image/binary metadata so real user folders like `Download` never fail with UTF-8 errors.
    private func readMultiFormatFile(at file: URL) throws -> String {
        let ext = file.pathExtension.lowercased()
        let data = try coordinatedReadData(at: file)
        let sizeStr = Self.formatBytes(Int64(data.count))

        // 1. PDF text extraction via PDFKit
        #if canImport(PDFKit)
        if ext == "pdf", let pdf = PDFDocument(data: data) {
            let pageCount = pdf.pageCount
            var parts: [String] = ["[PDF document: \(file.lastPathComponent), \(pageCount) pages, \(sizeStr)]"]
            var totalChars = 0
            for idx in 0..<pageCount {
                guard let text = pdf.page(at: idx)?.string?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !text.isEmpty else { continue }
                parts.append("--- Page \(idx + 1) ---\n\(text)")
                totalChars += text.count
                if totalChars >= 19_000 { break }
            }
            if parts.count == 1 {
                parts.append("(PDF contains no extractable text layer; it may be scanned images.)")
            }
            return parts.joined(separator: "\n\n")
        }
        #endif

        // 2. Office Documents (`.docx`, `.doc`, `.xlsx`, `.xls`, `.pptx`, `.ppt`, `.rtf`)
        if ["docx", "doc", "xlsx", "xls", "pptx", "ppt", "rtf"].contains(ext) {
            let extracted = OfficeDocumentParser.extractPlainText(data: data, fileName: file.lastPathComponent, maxChars: 19_000)
            if !extracted.isEmpty {
                return "[\(ext.uppercased()) document: \(file.lastPathComponent), \(sizeStr)]\n\n\(extracted)"
            }
        }

        // 3. Image metadata (instead of throwing UTF-8 decode error)
        if ["png", "jpg", "jpeg", "webp", "heic", "heif", "gif", "bmp", "tiff"].contains(ext) {
            var dimInfo = ""
            #if canImport(ImageIO)
            if let src = CGImageSourceCreateWithData(data as CFData, nil),
               let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
               let w = props[kCGImagePropertyPixelWidth] as? Int,
               let h = props[kCGImagePropertyPixelHeight] as? Int {
                dimInfo = ", \(w)x\(h) px"
            }
            #endif
            return "[Image file: \(file.lastPathComponent), format: \(ext.uppercased()), size: \(sizeStr)\(dimInfo)]"
        }

        // 4. Plain text / code / JSON / CSV / Markdown / HTML-backed `.doc` (UTF-8 -> UTF-16 -> GB18030 -> Latin1)
        if let decoded = Self.decodeTextData(data) {
            let trimmedHead = decoded.prefix(256).lowercased()
            if (ext == "doc" || ext == "rtf") && (trimmedHead.contains("<html") || trimmedHead.contains("<!doctype") || trimmedHead.contains("<w:document")) {
                let plain = Self.stripMarkupTags(decoded)
                if !plain.isEmpty {
                    return "[\(ext.uppercased()) document: \(file.lastPathComponent), \(sizeStr)]\n\n\(plain)"
                }
            }
            return decoded
        }

        return "[Binary file: \(file.lastPathComponent), extension: .\(ext.isEmpty ? "bin" : ext), size: \(sizeStr)]"
    }

    static func httpGetResult(_ data: Data, response: HTTPURLResponse, initialURL: URL) -> (output: String, succeeded: Bool) {
        // BoundedHTTP 已限制读取量，先清理脚本等标记，再按正文字符数截断。
        let raw = String(decoding: data, as: UTF8.self)
        let prefix = raw.prefix(512).lowercased()
        let isHTML = response.mimeType == "text/html" || response.mimeType == "application/xhtml+xml"
            || prefix.contains("<html") || prefix.contains("<!doctype") || prefix.contains("<body")
            || prefix.contains("<head") || prefix.drop(while: { $0.isWhitespace }).hasPrefix("<!--")
        let body = isHTML ? stripMarkupTags(raw) : raw
        let finalURLNote = response.url.map { $0 == initialURL ? "" : " (\($0.absoluteString))" } ?? ""
        let status = "HTTP \(response.statusCode)\(finalURLNote)"
        let success = (200..<300).contains(response.statusCode)
        if success && isHTML && body.isEmpty {
            return ("error: \(status) 未提取到可读正文", false)
        }
        return ("\(status)\n\(body.prefix(10_000))", success)
    }

    private func executeWebSearch(query: String, limit: Int) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let mobileUA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        let hasCJK = query.unicodeScalars.contains { (0x4E00...0x9FFF).contains($0.value) || (0x3400...0x4DBF).contains($0.value) }
        var diagnostics: [String] = []
        var cancelled = false

        func formatResults(_ items: [WebSearchResultItem], source: String) -> String {
            let formatted = items.enumerated().map { idx, item in
                var block = "\(idx + 1). \(item.title)\n   URL: \(item.link)"
                if !item.snippet.isEmpty {
                    block += "\n   摘要: \(item.snippet)"
                }
                return block
            }.joined(separator: "\n\n")
            return "Web search results for \"\(query)\" (via \(source)):\n\n\(formatted)"
        }

        func buildURL(base: String, items: [URLQueryItem]) -> URL? {
            guard !cancelled, !Task.isCancelled else { return nil }
            var comps = URLComponents(string: base)
            comps?.queryItems = items
            return comps?.url
        }

        func simplifyQuery(_ raw: String) -> String {
            var q = raw
            q = q.replacingOccurrences(of: #"\b(?:OR|AND)\b"#, with: " ", options: .regularExpression)
            q = q.replacingOccurrences(of: "\"", with: " ")
            q = q.replacingOccurrences(of: "“", with: " ").replacingOccurrences(of: "”", with: " ")
            q = q.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            return q.trimmingCharacters(in: .whitespacesAndNewlines)
        }

        func recordFailure(_ err: Error, source: String) {
            if err is CancellationError || (err as? URLError)?.code == .cancelled {
                cancelled = true
            } else if let u = err as? URLError {
                diagnostics.append("\(source):\(u.localizedDescription)[\(u.code.rawValue)]")
            } else {
                diagnostics.append("\(source):\(err.localizedDescription)")
            }
        }

        func fetchSogouMobile(searchText: String, label: String = "Sogou") async -> [WebSearchResultItem] {
            guard let url = buildURL(base: "https://m.sogou.com/web/searchList.jsp", items: [URLQueryItem(name: "keyword", value: searchText)]) else { return [] }
            var req = URLRequest(url: url)
            req.timeoutInterval = 8
            req.setValue(mobileUA, forHTTPHeaderField: "User-Agent")
            req.setValue("zh-CN,zh;q=0.9", forHTTPHeaderField: "Accept-Language")
            do {
                let (data, resp) = try await BoundedHTTP.read(req, limit: 640 * 1024, ephemeral: true)
                let redirect = resp.value(forHTTPHeaderField: "Location").flatMap { URL(string: $0, relativeTo: url) }
                if resp.url.map(BoundedHTTP.isCaptchaURL) == true
                    || ((300..<400).contains(resp.statusCode) && redirect.map(BoundedHTTP.isCaptchaURL) == true) {
                    diagnostics.append("\(label):验证码页")
                    return []
                }
                guard (200..<300).contains(resp.statusCode) else {
                    diagnostics.append("\(label):HTTP \(resp.statusCode)")
                    return []
                }
                let html = String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
                let items = Self.parseSogouMobileHTML(html, limit: limit)
                if items.isEmpty { diagnostics.append("\(label):0条") }
                return items
            } catch {
                recordFailure(error, source: label)
                return []
            }
        }

        func fetch360Mobile(searchText: String) async -> [WebSearchResultItem] {
            guard let url = buildURL(base: "https://m.so.com/s", items: [URLQueryItem(name: "q", value: searchText)]) else { return [] }
            var req = URLRequest(url: url)
            req.timeoutInterval = 6
            req.setValue(mobileUA, forHTTPHeaderField: "User-Agent")
            req.setValue("zh-CN,zh;q=0.9", forHTTPHeaderField: "Accept-Language")
            do {
                let (data, resp) = try await BoundedHTTP.read(req, limit: 640 * 1024, ephemeral: true)
                guard (200..<300).contains(resp.statusCode) else {
                    diagnostics.append("360:HTTP \(resp.statusCode)")
                    return []
                }
                if let finalHost = resp.url?.host?.lowercased(), finalHost.contains("captcha") {
                    diagnostics.append("360:验证码页")
                    return []
                }
                let html = String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
                let items = Self.parse360MobileHTML(html, limit: limit)
                if items.isEmpty { diagnostics.append("360:0条") }
                return items
            } catch {
                recordFailure(error, source: "360")
                return []
            }
        }

        func fetchBingRSS(host: String, searchText: String) async -> [WebSearchResultItem] {
            guard let url = buildURL(base: "https://\(host)/search", items: [
                URLQueryItem(name: "q", value: searchText),
                URLQueryItem(name: "format", value: "rss"),
            ]) else { return [] }
            var req = URLRequest(url: url)
            req.timeoutInterval = 3.5
            req.setValue(mobileUA, forHTTPHeaderField: "User-Agent")
            do {
                let (data, resp) = try await BoundedHTTP.read(req, limit: 384 * 1024, ephemeral: true)
                guard (200..<300).contains(resp.statusCode) else {
                    diagnostics.append("\(host):HTTP \(resp.statusCode)")
                    return []
                }
                let items = Self.parseRSSSearchItems(from: data, limit: limit)
                if items.isEmpty { diagnostics.append("\(host):0条") }
                return items
            } catch {
                recordFailure(error, source: host)
                return []
            }
        }

        func fetchDuckDuckGo(searchText: String) async -> [WebSearchResultItem] {
            guard let url = buildURL(base: "https://html.duckduckgo.com/html/", items: [URLQueryItem(name: "q", value: searchText)]) else { return [] }
            var req = URLRequest(url: url)
            req.timeoutInterval = 3.5
            req.setValue(mobileUA, forHTTPHeaderField: "User-Agent")
            do {
                let (data, resp) = try await BoundedHTTP.read(req, limit: 384 * 1024, ephemeral: true)
                guard (200..<300).contains(resp.statusCode) else {
                    diagnostics.append("DDG:HTTP \(resp.statusCode)")
                    return []
                }
                let html = String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
                let items = Self.parseDuckDuckGoHTML(html, limit: limit)
                if items.isEmpty { diagnostics.append("DDG:0条") }
                return items
            } catch {
                recordFailure(error, source: "DDG")
                return []
            }
        }

        let simplified = simplifyQuery(query)
        let hasComplexSyntax = (simplified != query && !simplified.isEmpty)

        // Sogou Mobile (ephemeral no-cookie) is the most reliable China-reachable HTTPS engine without CAPTCHA walls;
        // try it first for CJK queries, and keep it as a fast fallback for non-CJK queries when Bing/DDG are unreachable.
        if hasCJK {
            let sogouItems = await fetchSogouMobile(searchText: query)
            if !sogouItems.isEmpty { return (formatResults(sogouItems, source: "Sogou Search"), nil, true) }

            if hasComplexSyntax {
                let relaxedSogou = await fetchSogouMobile(searchText: simplified, label: "Sogou(简化词)")
                if !relaxedSogou.isEmpty { return (formatResults(relaxedSogou, source: "Sogou Search"), nil, true) }
            }

            let cnBing = await fetchBingRSS(host: "cn.bing.com", searchText: hasComplexSyntax ? simplified : query)
            if !cnBing.isEmpty { return (formatResults(cnBing, source: "Bing CN"), nil, true) }

            let soItems = await fetch360Mobile(searchText: hasComplexSyntax ? simplified : query)
            if !soItems.isEmpty { return (formatResults(soItems, source: "360 Search"), nil, true) }

            let globalBing = await fetchBingRSS(host: "www.bing.com", searchText: hasComplexSyntax ? simplified : query)
            if !globalBing.isEmpty { return (formatResults(globalBing, source: "Bing"), nil, true) }
        } else {
            let globalBing = await fetchBingRSS(host: "www.bing.com", searchText: query)
            if !globalBing.isEmpty { return (formatResults(globalBing, source: "Bing"), nil, true) }

            let cnBing = await fetchBingRSS(host: "cn.bing.com", searchText: query)
            if !cnBing.isEmpty { return (formatResults(cnBing, source: "Bing CN"), nil, true) }

            let sogouItems = await fetchSogouMobile(searchText: hasComplexSyntax ? simplified : query)
            if !sogouItems.isEmpty { return (formatResults(sogouItems, source: "Sogou Search"), nil, true) }

            let ddgItems = await fetchDuckDuckGo(searchText: query)
            if !ddgItems.isEmpty { return (formatResults(ddgItems, source: "DuckDuckGo"), nil, true) }
        }

        if cancelled || Task.isCancelled { return ("error: 网络搜索已取消", nil, false) }
        let diagNote = diagnostics.isEmpty ? "" : " (\(diagnostics.joined(separator: "; ")))"
        return ("No web search results returned for \"\(query)\"\(diagNote). Try refining keywords or answering from existing knowledge.", nil, false)
    }

    public static func parse360MobileHTML(_ html: String, limit: Int = 8) -> [WebSearchResultItem] {
        guard let cardSplitRegex = try? NSRegularExpression(
            pattern: #"<div[^>]*class="[^"]*g-card[^"]*res-list[^"]*""#,
            options: [.caseInsensitive]
        ),
        let titleRegex = try? NSRegularExpression(
            pattern: #"<h3[^>]*class="[^"]*res-title[^"]*"[^>]*>([\s\S]*?)</h3>"#,
            options: [.caseInsensitive]
        ),
        let jumpHrefRegex = try? NSRegularExpression(
            pattern: #"href="([^"]*m\.so\.com/jump\?[^"]+)""#,
            options: [.caseInsensitive]
        ),
        let pcurlRegex = try? NSRegularExpression(
            pattern: #"data-pcurl="([^"]+)""#,
            options: [.caseInsensitive]
        ),
        let summaryRegex = try? NSRegularExpression(
            pattern: #"<(?:p|div)[^>]*class="[^"]*summary[^"]*"[^>]*>([\s\S]*?)</(?:p|div)>"#,
            options: [.caseInsensitive]
        ) else { return [] }

        let ns = html as NSString
        let matches = cardSplitRegex.matches(in: html, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return [] }

        var results: [WebSearchResultItem] = []
        var seenLinks = Set<String>()
        for idx in 0..<matches.count {
            let start = matches[idx].range.location
            let end = (idx + 1 < matches.count) ? matches[idx + 1].range.location : ns.length
            let slice = ns.substring(with: NSRange(location: start, length: min(end - start, 12_000)))
            let sliceNS = slice as NSString
            let sliceRange = NSRange(location: 0, length: sliceNS.length)

            guard let titleMatch = titleRegex.firstMatch(in: slice, range: sliceRange),
                  titleMatch.numberOfRanges >= 2 else { continue }
            let title = stripInlineSearchMarkup(sliceNS.substring(with: titleMatch.range(at: 1)))
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if title.isEmpty || title.contains("猜您关注") || title.contains("相关推荐") || title.contains("大家还在搜") || title.contains("其他人还在搜") {
                continue
            }

            var resolvedLink = ""
            if let hrefMatch = jumpHrefRegex.firstMatch(in: slice, range: sliceRange),
               hrefMatch.numberOfRanges >= 2 {
                let rawJump = decodeBasicEntities(sliceNS.substring(with: hrefMatch.range(at: 1)))
                if let comps = URLComponents(string: rawJump),
                   let u = comps.queryItems?.first(where: { $0.name == "u" })?.value {
                    resolvedLink = u
                }
            }
            if resolvedLink.isEmpty,
               let pcMatch = pcurlRegex.firstMatch(in: slice, range: sliceRange),
               pcMatch.numberOfRanges >= 2 {
                resolvedLink = decodeBasicEntities(sliceNS.substring(with: pcMatch.range(at: 1)))
            }
            guard resolvedLink.hasPrefix("http://") || resolvedLink.hasPrefix("https://"),
                  !resolvedLink.contains("m.so.com/s?"),
                  !resolvedLink.contains("ai.so.com/search/") else { continue }

            var snippet = ""
            if let sumMatch = summaryRegex.firstMatch(in: slice, range: sliceRange),
               sumMatch.numberOfRanges >= 2 {
                snippet = stripInlineSearchMarkup(sliceNS.substring(with: sumMatch.range(at: 1)))
                    .trimmingCharacters(in: .whitespacesAndNewlines)
            }

            if seenLinks.insert(resolvedLink).inserted {
                results.append(WebSearchResultItem(title: title, link: resolvedLink, snippet: String(snippet.prefix(280))))
                if results.count >= limit { break }
            }
        }
        return results
    }

    public static func parseSogouMobileHTML(_ html: String, limit: Int = 8) -> [WebSearchResultItem] {
        // Support BOTH Sogou mobile card layouts:
        // 1) `<a href="..."><h3 ...>...</h3></a>` (standard web cards)
        // 2) `<h3 ...><a href="...">...</a></h3>` (enterprise / VR cards)
        guard let anchorWrapsH3 = try? NSRegularExpression(
            pattern: #"<a[^>]*href="([^"]+)"[^>]*>(?:(?!</a\b)[\s\S]){0,260}?<h3[^>]*>([\s\S]*?)</h3>(?:(?!</a\b)[\s\S]){0,160}?</a>"#,
            options: [.caseInsensitive]
        ),
        let h3WrapsAnchor = try? NSRegularExpression(
            pattern: #"<h3[^>]*>(?:(?!</h3\b)[\s\S]){0,260}?<a[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>(?:(?!</h3\b)[\s\S]){0,160}?</h3>"#,
            options: [.caseInsensitive]
        ),
        let embeddedURLRegex = try? NSRegularExpression(
            pattern: #"(?:[?&]|&amp;)(?:url|pcurl)=(https?%3A%2F%2F[^&"' ]+)"#,
            options: [.caseInsensitive]
        ) else { return [] }

        let ns = html as NSString
        let fullRange = NSRange(location: 0, length: ns.length)
        var candidates: [(location: Int, end: Int, rawHref: String, rawTitle: String)] = []

        for m in anchorWrapsH3.matches(in: html, range: fullRange) where m.numberOfRanges >= 3 {
            candidates.append((
                m.range.location,
                m.range.location + m.range.length,
                ns.substring(with: m.range(at: 1)),
                ns.substring(with: m.range(at: 2))
            ))
        }
        for m in h3WrapsAnchor.matches(in: html, range: fullRange) where m.numberOfRanges >= 3 {
            candidates.append((
                m.range.location,
                m.range.location + m.range.length,
                ns.substring(with: m.range(at: 1)),
                ns.substring(with: m.range(at: 2))
            ))
        }
        candidates.sort { $0.location < $1.location }

        var results: [WebSearchResultItem] = []
        var seenLinks = Set<String>()

        for (idx, item) in candidates.enumerated() {
            let rawHref = decodeBasicEntities(item.rawHref)
            let title = stripInlineSearchMarkup(item.rawTitle)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty,
                  !title.hasSuffix("- 搜狗图片"),
                  !title.contains("大家还在搜"),
                  !title.contains("相关搜索"),
                  !title.contains("猜您关注") else { continue }

            var resolvedLink = ""
            if let m = embeddedURLRegex.firstMatch(in: rawHref, range: NSRange(location: 0, length: (rawHref as NSString).length)),
               m.numberOfRanges >= 2 {
                let encoded = (rawHref as NSString).substring(with: m.range(at: 1))
                resolvedLink = encoded.removingPercentEncoding ?? encoded
            } else if let comps = URLComponents(string: rawHref.hasPrefix("http") ? rawHref : "https://m.sogou.com/\(rawHref)"),
                      let target = comps.queryItems?.first(where: { $0.name == "url" || $0.name == "pcurl" })?.value {
                resolvedLink = target
            } else if rawHref.hasPrefix("http://") || rawHref.hasPrefix("https://") {
                resolvedLink = rawHref
            }
            guard resolvedLink.hasPrefix("http://") || resolvedLink.hasPrefix("https://"),
                  !resolvedLink.contains("pic.sogou.com"),
                  !resolvedLink.contains("m.sogou.com/web/searchList") else { continue }

            let nextCardStart = (idx + 1 < candidates.count) ? candidates[idx + 1].location : ns.length
            let tailLen = min(1400, max(0, nextCardStart - item.end))
            var snippet = ""
            if tailLen > 0 {
                let tail = ns.substring(with: NSRange(location: item.end, length: tailLen))
                // Remove any incomplete trailing `<...` tag before stripping markup so `<div class=...` never leaks into snippets!
                let cleaned = stripInlineSearchMarkup(tail)
                    .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if cleaned.count > 12 {
                    snippet = String(cleaned.prefix(240))
                }
            }

            if seenLinks.insert(resolvedLink).inserted {
                results.append(WebSearchResultItem(title: title, link: resolvedLink, snippet: snippet))
                if results.count >= limit { break }
            }
        }
        return results
    }

    private static func stripInlineSearchMarkup(_ text: String) -> String {
        let withoutInline = text.replacingOccurrences(
            of: #"</?(?:em|b|strong|i|span|mark)(?:\s[^>]*)?>"#,
            with: "",
            options: [.regularExpression, .caseInsensitive]
        )
        return stripMarkupTags(withoutInline)
    }

    private static func decodeBasicEntities(_ text: String) -> String {
        text
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
    }

    public struct WebSearchResultItem: Equatable, Sendable {
        public let title: String
        public let link: String
        public let snippet: String
    }

    public static func parseRSSSearchItems(from data: Data, limit: Int = 8) -> [WebSearchResultItem] {
        final class RSSDelegate: NSObject, XMLParserDelegate {
            var items: [WebSearchResultItem] = []
            let limit: Int
            var inItem = false
            var currentTag = ""
            var titleBuf = ""
            var linkBuf = ""
            var descBuf = ""

            init(limit: Int) { self.limit = limit }

            func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
                let tag = elementName.lowercased()
                if tag == "item" {
                    inItem = true
                    currentTag = ""
                    titleBuf = ""
                    linkBuf = ""
                    descBuf = ""
                } else if inItem && (tag == "title" || tag == "link" || tag == "description") {
                    currentTag = tag
                }
            }

            func parser(_ parser: XMLParser, foundCharacters string: String) {
                guard inItem else { return }
                switch currentTag {
                case "title": titleBuf += string
                case "link": linkBuf += string
                case "description": descBuf += string
                default: break
                }
            }

            func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
                guard inItem, let string = String(data: CDATABlock, encoding: .utf8) else { return }
                switch currentTag {
                case "title": titleBuf += string
                case "link": linkBuf += string
                case "description": descBuf += string
                default: break
                }
            }

            func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
                let tag = elementName.lowercased()
                if tag == "item", inItem {
                    inItem = false
                    currentTag = ""
                    let title = LocalSandboxToolEngine.stripMarkupTags(titleBuf).trimmingCharacters(in: .whitespacesAndNewlines)
                    let link = linkBuf.trimmingCharacters(in: .whitespacesAndNewlines)
                    let desc = LocalSandboxToolEngine.stripMarkupTags(descBuf).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !title.isEmpty && !link.isEmpty && items.count < limit {
                        items.append(WebSearchResultItem(title: title, link: link, snippet: String(desc.prefix(260))))
                    }
                } else if inItem && tag == currentTag {
                    currentTag = ""
                }
            }
        }
        let delegate = RSSDelegate(limit: limit)
        let parser = XMLParser(data: data)
        parser.delegate = delegate
        parser.parse()
        return delegate.items
    }

    private static func parseDuckDuckGoHTML(_ html: String, limit: Int) -> [WebSearchResultItem] {
        guard let linkRegex = try? NSRegularExpression(
            pattern: #"<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>"#,
            options: [.caseInsensitive]
        ) else { return [] }
        let ns = html as NSString
        let matches = linkRegex.matches(in: html, range: NSRange(location: 0, length: ns.length))
        var out: [WebSearchResultItem] = []
        for m in matches.prefix(limit) where m.numberOfRanges >= 3 {
            let rawHref = ns.substring(with: m.range(at: 1))
            let title = stripMarkupTags(ns.substring(with: m.range(at: 2))).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty, !rawHref.isEmpty else { continue }
            var cleanURL = rawHref
            if let comps = URLComponents(string: rawHref),
               let uddg = comps.queryItems?.first(where: { $0.name == "uddg" })?.value {
                cleanURL = uddg
            }
            out.append(WebSearchResultItem(title: title, link: cleanURL, snippet: ""))
        }
        return out
    }

    private static func decodeTextData(_ data: Data) -> String? {
        // Reject obvious binary files (NUL bytes inside non-UTF16 payload)
        if let utf8 = String(data: data, encoding: .utf8), !utf8.contains("\0") {
            return utf8
        }
        if data.count >= 2 && ((data[0] == 0xFF && data[1] == 0xFE) || (data[0] == 0xFE && data[1] == 0xFF)),
           let utf16 = String(data: data, encoding: .utf16) {
            return utf16
        }
        let sample = data.prefix(min(data.count, 4096))
        if sample.contains(0) { return nil }
        let gbEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        if let gb = String(data: data, encoding: gbEnc) {
            return gb
        }
        return String(data: data, encoding: .isoLatin1)
    }

    public static func stripMarkupTags(_ raw: String) -> String {
        var s = raw
        // 顺序匹配，避免脚本中的注释起始符或自闭合 SVG 吞掉后面的正文。
        let hiddenBlocks = #"(?is)<!--.*?(?:-->|\z)|<svg\b[^>]*?/\s*>|<(style|script|noscript|svg)\b[^>]*>.*?(?:</\1\s*>|\z)"#
        s = s.replacingOccurrences(of: hiddenBlocks, with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?i)</?(?:p|div|tr|li|h[1-6]|section|article|header|footer|w:p|br\s*/?)(?:\s[^>]*)?>"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"<[^>]+>"#, with: " ", options: .regularExpression)
        // Strip incomplete truncated trailing HTML tag (e.g. `<div class="text__sa...`) so raw tags never leak
        s = s.replacingOccurrences(of: #"<[^>]*$"#, with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
        // Collapse horizontal whitespace AND whitespace-padded blank lines (`\n \n \n`) cleanly
        s = s.replacingOccurrences(of: #"[ \t\r]+"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #" *\n *"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Executes interactive commands inside the iOS Workbench Built-in Terminal, respecting working directory and permission mode.
    public func runTerminalCommand(
        _ rawCommand: String,
        currentSubpath: String = "",
        permission: LocalPermissionMode = .auto
    ) async -> (output: String, isError: Bool, newSubpath: String) {
        let trimmed = rawCommand.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return ("", false, currentSubpath) }
        var parts: [String] = []
        var token = ""
        var quote: Character?
        var escaped = false
        for char in trimmed {
            if escaped {
                token.append(char)
                escaped = false
            } else if char == "\\", quote != "'" {
                escaped = true
            } else if let delimiter = quote {
                if char == delimiter { quote = nil } else { token.append(char) }
            } else if char == "\"" || char == "'" {
                quote = char
            } else if char.isWhitespace && parts.count < 2 {
                if !token.isEmpty { parts.append(token); token = "" }
            } else {
                token.append(char)
            }
        }
        guard quote == nil, !escaped else { return ("error: 引号或转义未闭合", true, currentSubpath) }
        if !token.isEmpty { parts.append(token) }
        guard !parts.isEmpty else { return ("", false, currentSubpath) }

        func pathArguments(_ path: String) -> String {
            // 字符串字典始终可编码为 JSON。
            let data = try! JSONSerialization.data(withJSONObject: ["path": path])
            return String(decoding: data, as: UTF8.self)
        }
        let cmd = parts[0].lowercased()

        func joinedPath(_ arg: String) -> String {
            let clean = arg.trimmingCharacters(in: .whitespacesAndNewlines)
            if clean.isEmpty || clean == "." { return currentSubpath }
            if clean == "/" { return "" }
            if clean.hasPrefix("/") { return String(clean.dropFirst()) }
            return currentSubpath.isEmpty ? clean : "\(currentSubpath)/\(clean)"
        }

        switch cmd {
        case "help":
            return ("""
            DSHarness Go iOS 沙箱终端命令：
              ls [dir]           列出工作区文件
              cd <dir>           切换当前沙箱子目录（cd / 回根目录）
              pwd                查看当前工作区路径
              cat <file>         查看文本/源码内容
              grep <kw> [dir]    在工作区全文检索关键字
              find [kw]          递归列出匹配的文件路径
              mkdir <dir>        新建子目录
              touch <file>       创建空文件
              write <f> <txt>    写入内容到文件
              rm <path>          删除文件或目录
              clear              清空当前终端输出
            """, false, currentSubpath)
        case "pwd":
            let display = currentSubpath.isEmpty ? "/" : "/\(currentSubpath)"
            return ("\(display)  (\(workspaceRoot.path))", false, currentSubpath)
        case "cd":
            let arg = parts.count > 1 ? parts[1] : "/"
            if arg == "/" || arg == "~" { return ("/", false, "") }
            let candidateRel = joinedPath(arg)
            do {
                let resolved = try resolveSafePath(candidateRel)
                var isDir: ObjCBool = false
                guard FileManager.default.fileExists(atPath: resolved.path, isDirectory: &isDir), isDir.boolValue else {
                    return ("cd: not a directory: \(arg)", true, currentSubpath)
                }
                let basePath = workspaceRoot.resolvingSymlinksInPath().standardizedFileURL.path
                let newRel = resolved.path == basePath
                    ? ""
                    : String(resolved.path.dropFirst(basePath.count + 1))
                return (newRel.isEmpty ? "/" : "/\(newRel)", false, newRel)
            } catch {
                return ("error: \(error.localizedDescription)", true, currentSubpath)
            }
        case "ls":
            let target = parts.count > 1 ? joinedPath(parts[1]) : currentSubpath
            let res = await executeTool(name: "list_files", argumentsJSON: pathArguments(target), permission: permission)
            return (res.output, !res.succeeded, currentSubpath)
        case "cat":
            guard parts.count > 1 else { return ("用法: cat <file>", true, currentSubpath) }
            let target = joinedPath(parts[1])
            let res = await executeTool(name: "read_file", argumentsJSON: pathArguments(target), permission: permission)
            return (res.output, !res.succeeded, currentSubpath)
        case "grep":
            guard parts.count > 1 else { return ("用法: grep <keyword> [dir]", true, currentSubpath) }
            let targetDir = parts.count > 2 ? joinedPath(parts[2]) : currentSubpath
            let jsonObj: [String: Any] = ["query": parts[1], "path": targetDir]
            let jsonData = (try? JSONSerialization.data(withJSONObject: jsonObj)) ?? Data()
            let res = await executeTool(name: "search_files", argumentsJSON: String(data: jsonData, encoding: .utf8) ?? "{}", permission: permission)
            return (res.output, !res.succeeded, currentSubpath)
        case "find":
            do {
                let filter = parts.count > 1 ? parts[1] : ""
                let dir = try resolveSafePath(currentSubpath)
                let basePath = workspaceRoot.resolvingSymlinksInPath().standardizedFileURL.path
                var rows: [String] = []
                if let enumerator = FileManager.default.enumerator(at: dir, includingPropertiesForKeys: nil, options: [.skipsHiddenFiles]) {
                    while let u = enumerator.nextObject() as? URL {
                        guard let resolved = try? Self.resolveCanonicalURL(u),
                              resolved.path.hasPrefix(basePath + "/") else { continue }
                        let rel = String(resolved.path.dropFirst(basePath.count + 1))
                        if filter.isEmpty || rel.localizedCaseInsensitiveContains(filter) {
                            rows.append(rel)
                            if rows.count >= 80 { break }
                        }
                    }
                }
                return (rows.isEmpty ? "(no matches)" : rows.joined(separator: "\n"), false, currentSubpath)
            } catch {
                return ("error: \(error.localizedDescription)", true, currentSubpath)
            }
        case "mkdir":
            guard permission != .readOnly else { return ("error: ReadOnly 模式下禁止 mkdir", true, currentSubpath) }
            guard parts.count > 1 else { return ("用法: mkdir <dir>", true, currentSubpath) }
            do {
                let dir = try resolveSafePath(joinedPath(parts[1]))
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                return ("created directory \(parts[1])", false, currentSubpath)
            } catch {
                return ("error: \(error.localizedDescription)", true, currentSubpath)
            }
        case "touch":
            guard permission != .readOnly else { return ("error: ReadOnly 模式下禁止 touch", true, currentSubpath) }
            guard parts.count > 1 else { return ("用法: touch <file>", true, currentSubpath) }
            do {
                let file = try resolveSafePath(joinedPath(parts[1]))
                if !FileManager.default.fileExists(atPath: file.path) {
                    try Data().write(to: file, options: .atomic)
                }
                return ("touched \(parts[1])", false, currentSubpath)
            } catch {
                return ("error: \(error.localizedDescription)", true, currentSubpath)
            }
        case "write":
            guard permission != .readOnly else { return ("error: ReadOnly 模式下禁止写入", true, currentSubpath) }
            guard parts.count >= 3 else { return ("用法: write <file> <content>", true, currentSubpath) }
            do {
                let file = try resolveSafePath(joinedPath(parts[1]))
                try Data(parts[2].utf8).write(to: file, options: .atomic)
                return ("wrote \(parts[2].count) chars to \(parts[1])", false, currentSubpath)
            } catch {
                return ("error: \(error.localizedDescription)", true, currentSubpath)
            }
        case "rm":
            guard parts.count > 1 else { return ("用法: rm <path>", true, currentSubpath) }
            let target = joinedPath(parts[1])
            let res = await executeTool(name: "delete_file", argumentsJSON: pathArguments(target), permission: permission)
            return (res.output, !res.succeeded, currentSubpath)
        default:
            return ("未知命令 '\(cmd)'，输入 help 查看内置沙箱命令（连接电脑端后可向桌面发送 / 命令）。", true, currentSubpath)
        }
    }

    public static func openAIToolsSchema() -> [[String: Any]] {
        toolsSchema(
            taskMode: .smart,
            allowWrite: true,
            allowNetwork: true,
            allowImage: false,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: false
        )
    }

    private func executeCreateOfficeDocument(args: [String: Any]) -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let rawFormat = ((args["format"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let rawName = ((args["filename"] as? String) ?? (args["path"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let title = (args["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let subtitle = (args["subtitle"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let markdown = (args["content_markdown"] as? String) ?? (args["content"] as? String)

        let inferredFormat: String = {
            if !rawFormat.isEmpty { return rawFormat }
            let lower = rawName.lowercased()
            if lower.hasSuffix(".pptx") || lower.hasSuffix(".ppt") { return "pptx" }
            if lower.hasSuffix(".xlsx") || lower.hasSuffix(".xls") { return "xlsx" }
            return "docx"
        }()

        let ext: String
        let payload: Data
        let formatDesc: String

        switch inferredFormat {
        case "pptx", "ppt", "powerpoint", "slides":
            ext = "pptx"
            formatDesc = "PowerPoint (.pptx)"
            var slides: [OfficeDocumentGenerator.SlideSpec] = []
            if let rawSlides = args["slides"] as? [[String: Any]] {
                for item in rawSlides {
                    let sTitle = (item["title"] as? String) ?? ""
                    let sSub = item["subtitle"] as? String
                    let sNotes = item["notes"] as? String
                    var bullets: [String] = []
                    if let arr = item["bullets"] as? [Any] {
                        bullets = arr.map { "\($0)" }.filter { !$0.isEmpty }
                    } else if let body = item["body"] as? String, !body.isEmpty {
                        bullets = body.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                    }
                    slides.append(OfficeDocumentGenerator.SlideSpec(title: sTitle, subtitle: sSub, bullets: bullets, notes: sNotes))
                }
            }
            payload = OfficeDocumentGenerator.generatePptx(title: title, subtitle: subtitle, slides: slides, markdown: markdown)

        case "xlsx", "xls", "excel", "spreadsheet":
            ext = "xlsx"
            formatDesc = "Excel (.xlsx)"
            var sheets: [OfficeDocumentGenerator.SheetSpec] = []
            if let rawSheets = args["sheets"] as? [[String: Any]] {
                for (idx, item) in rawSheets.enumerated() {
                    let sName = (item["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                    let headers = (item["headers"] as? [Any])?.map { "\($0)" } ?? []
                    let rows: [[String]] = (item["rows"] as? [[Any]])?.map { row in row.map { "\($0)" } } ?? []
                    sheets.append(OfficeDocumentGenerator.SheetSpec(
                        name: (sName?.isEmpty == false ? sName! : "Sheet\(idx + 1)"),
                        headers: headers,
                        rows: rows
                    ))
                }
            } else if let headers = (args["headers"] as? [Any])?.map({ "\($0)" }),
                      let rows = (args["rows"] as? [[Any]])?.map({ row in row.map { "\($0)" } }) {
                sheets.append(OfficeDocumentGenerator.SheetSpec(name: title?.isEmpty == false ? title! : "Sheet1", headers: headers, rows: rows))
            }
            payload = OfficeDocumentGenerator.generateXlsx(sheets: sheets, fallbackMarkdownOrCsv: (args["csv"] as? String) ?? markdown)

        default:
            ext = "docx"
            formatDesc = "Word (.docx)"
            var sections: [OfficeDocumentGenerator.WordSectionSpec] = []
            if let rawSections = args["sections"] as? [[String: Any]] {
                for item in rawSections {
                    let heading = item["heading"] as? String
                    let level = (item["level"] as? Int) ?? 1
                    let paragraphs = (item["paragraphs"] as? [Any])?.map { "\($0)" } ?? []
                    let bullets = (item["bullets"] as? [Any])?.map { "\($0)" } ?? []
                    var tHeaders: [String] = []
                    var tRows: [[String]] = []
                    if let tbl = item["table"] as? [String: Any] {
                        tHeaders = (tbl["headers"] as? [Any])?.map { "\($0)" } ?? []
                        tRows = (tbl["rows"] as? [[Any]])?.map { r in r.map { "\($0)" } } ?? []
                    }
                    sections.append(OfficeDocumentGenerator.WordSectionSpec(
                        heading: heading,
                        level: level,
                        paragraphs: paragraphs,
                        bullets: bullets,
                        tableHeaders: tHeaders,
                        tableRows: tRows
                    ))
                }
            }
            payload = OfficeDocumentGenerator.generateDocx(title: title, subtitle: subtitle, markdown: markdown, sections: sections)
        }

        let defaultStem = title?.isEmpty == false ? title! : "document"
        let relPath = OfficeDocumentGenerator.sanitizeFileName(rawName.isEmpty ? defaultStem : rawName, expectedExt: ext)
        do {
            let dest = try resolveSafePath(relPath)
            try FileManager.default.createDirectory(at: dest.deletingLastPathComponent(), withIntermediateDirectories: true)
            try payload.write(to: dest, options: .atomic)
            let delivered = DeliveredFile(
                name: dest.lastPathComponent,
                relativePath: relPath,
                sizeBytes: Int64(payload.count),
                kind: .office,
                localURLString: dest.absoluteString,
                inlineContent: nil
            )
            return ("created \(formatDesc) file '\(relPath)' (\(Self.formatBytes(Int64(payload.count)))). The file card has been delivered to the user for direct in-app preview, sharing, and download.", delivered, true)
        } catch {
            return ("error: failed to save Office document: \(error.localizedDescription)", nil, false)
        }
    }

    /// Whitelisted OpenAI function-calling schemas filtered by active ChatTaskMode, permission policy, multimodal readiness, and system tools toggle.
    public static func toolsSchema(
        taskMode: ChatTaskMode,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool,
        allowMusic: Bool,
        allowVideo: Bool,
        allowSystemActions: Bool,
        hasBoundWorkspace: Bool = false,
        allowOfficeDocuments: Bool = false,
        allowPlaceSearch: Bool = false,
        allowWebSearch: Bool = false,
        allowNavigation: Bool = true,
        nativeCapabilities: NativeCapabilitySettings? = nil
    ) -> [[String: Any]] {
        let settings = nativeCapabilities ?? NativeCapabilitySettings()
        var tools: [[String: Any]] = []

        if allowWebSearch && allowNetwork {
            tools.append([
                "type": "function",
                "function": [
                    "name": "web_search",
                    "description": "Search the public internet for companies, organizations, news, documentation, facts, people, and general knowledge. Prefer web_search for any research or information lookup (NEVER substitute search_places for web research).",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "query": [
                                "type": "string",
                                "description": "Search query keywords (e.g. '厦门 纸猴子 公司 工商 官网', 'Swift 6 concurrency guide')",
                            ],
                            "count": [
                                "type": "integer",
                                "description": "Optional number of results to return (1-10, default 6).",
                            ],
                        ],
                        "required": ["query"],
                    ],
                ],
            ])
        }

        if allowPlaceSearch && allowNetwork && settings.locationAndWeather {
            tools.append([
                "type": "function",
                "function": [
                    "name": "search_places",
                    "description": "Search physical nearby stores, restaurants, cafes, or attractions using Apple Maps / AutoNavi POI data. ONLY call this tool (at most once per turn) when the user explicitly asks for physical addresses, nearby shops/food, or map navigation. NEVER call this for company background research, general knowledge, or when the user asks not to use maps.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "query": [
                                "type": "string",
                                "description": "What kind of place to search for (e.g. '美食 餐厅', '火锅', '咖啡馆', '好玩 景点', '肯德基')",
                            ],
                            "location": [
                                "type": "string",
                                "description": "Optional city, district, or landmark (e.g. '新宿', '厦门中山路', '成都太古里'). Omit or pass empty string to search using the configured city or precise location.",
                            ],
                            "category": [
                                "type": "string",
                                "description": "Short category label e.g. 美食, 游玩, 咖啡, 夜生活, 购物",
                            ],
                        ],
                        "required": ["query"],
                    ],
                ],
            ])
        }

        if allowWrite && (allowOfficeDocuments || taskMode.allowsWorkspaceTools || hasBoundWorkspace) {
            tools.append([
                "type": "function",
                "function": [
                    "name": "create_office_document",
                    "description": "Generate a real, standard Microsoft Office binary deliverable file (.docx Word document, .pptx PowerPoint deck, or .xlsx Excel workbook) saved to the workspace and delivered immediately as a previewable/downloadable attachment card. ALWAYS use this tool whenever the user asks for Word, PPT, or Excel files.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "format": [
                                "type": "string",
                                "enum": ["docx", "pptx", "xlsx"],
                                "description": "Target Office file format: docx (Word), pptx (PowerPoint), or xlsx (Excel spreadsheet).",
                            ],
                            "filename": [
                                "type": "string",
                                "description": "Output filename e.g. 季度总结.docx, 产品发布.pptx, 销售明细.xlsx",
                            ],
                            "title": ["type": "string", "description": "Document or presentation title"],
                            "subtitle": ["type": "string", "description": "Optional subtitle, author, or date"],
                            "content_markdown": [
                                "type": "string",
                                "description": "For docx: full Markdown body (supports #/##/### headings, **bold**, bullet/numbered lists, > quotes, code blocks, and Markdown | tables |). Also accepted as fallback for pptx (split by --- or ## headings) and xlsx (Markdown table or CSV).",
                            ],
                            "sections": [
                                "type": "array",
                                "description": "Optional structured sections for docx",
                                "items": [
                                    "type": "object",
                                    "properties": [
                                        "heading": ["type": "string"],
                                        "level": ["type": "integer"],
                                        "paragraphs": ["type": "array", "items": ["type": "string"]],
                                        "bullets": ["type": "array", "items": ["type": "string"]],
                                        "table": [
                                            "type": "object",
                                            "properties": [
                                                "headers": ["type": "array", "items": ["type": "string"]],
                                                "rows": ["type": "array", "items": ["type": "array", "items": ["type": "string"]]],
                                            ],
                                        ],
                                    ],
                                ],
                            ],
                            "slides": [
                                "type": "array",
                                "description": "Slides array for pptx",
                                "items": [
                                    "type": "object",
                                    "properties": [
                                        "title": ["type": "string"],
                                        "subtitle": ["type": "string"],
                                        "bullets": ["type": "array", "items": ["type": "string"]],
                                        "notes": ["type": "string"],
                                    ],
                                    "required": ["title"],
                                ],
                            ],
                            "sheets": [
                                "type": "array",
                                "description": "Worksheets array for xlsx",
                                "items": [
                                    "type": "object",
                                    "properties": [
                                        "name": ["type": "string"],
                                        "headers": ["type": "array", "items": ["type": "string"]],
                                        "rows": ["type": "array", "items": ["type": "array", "items": ["type": "string"]]],
                                    ],
                                ],
                            ],
                        ],
                        "required": ["format", "filename"],
                    ],
                ],
            ])
        }

        // 旧调用方的纯聊天和无人值守任务保留原工具范围。
        if nativeCapabilities != nil || (taskMode.allowsSystemActions && allowSystemActions) {
            func add(_ tool: NativeTool, _ description: String, _ properties: [String: Any] = [:], required: [String] = []) {
                guard settings.allows(tool, mode: taskMode, allowWrite: allowWrite) else { return }
                tools.append(["type": "function", "function": [
                    "name": tool.rawValue, "description": description,
                    "parameters": ["type": "object", "properties": properties, "required": required],
                ]])
            }
            add(.location, "Get the current device location only when requested, at the user's chosen precision.")
            if allowNetwork {
                add(.weather, "Get weather and attach a forecast card. Omit city for local weather.", [
                    "city": ["type": "string"], "day": ["type": "string", "enum": ["today", "tomorrow"]],
                ])
            }
            add(.status, "Get local time, time zone, battery, charging, network and appearance.")
            add(.events, "Read up to 20 calendar events in an ISO-8601 interval, default next 7 days.", [
                "start_iso": ["type": "string"], "end_iso": ["type": "string"],
                "days_ahead": ["type": "integer", "minimum": 1, "default": 7],
            ])
            add(.reminders, "Read up to 30 reminders.", ["include_completed": ["type": "boolean", "default": false]])
            add(.contacts, "Find up to 10 contacts by a specific name. Never list all contacts.",
                ["query": ["type": "string", "minLength": 1]], required: ["query"])
            add(.readClipboard, "Read plain text from the clipboard.")
            add(.writeClipboard, "Replace clipboard text.", ["text": ["type": "string"]], required: ["text"])
        }

        guard taskMode.allowsTools else { return tools }

        if taskMode.allowsWorkspaceTools || hasBoundWorkspace {
            tools.append([
                "type": "function",
                "function": [
                    "name": "list_files",
                    "description": "List files and folders inside the currently bound iOS workspace directory (external iOS folder or sandbox). Pass path=\"\" for the bound workspace root.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "path": ["type": "string", "description": "Relative directory path (empty string for workspace root)"],
                            "recursive": ["type": "boolean", "description": "List nested subfolders up to depth 2 (default true for root)"],
                        ],
                    ],
                ],
            ])
            tools.append([
                "type": "function",
                "function": [
                    "name": "read_file",
                    "description": "Read a file inside the currently bound workspace directory. Supports UTF-8/GBK/UTF-16 text, code, JSON, CSV, Markdown, PDF text, Word .docx/.doc, Excel .xlsx, PowerPoint .pptx, and image metadata.",
                    "parameters": [
                        "type": "object",
                        "properties": ["path": ["type": "string", "description": "Relative file path inside the bound workspace"]],
                        "required": ["path"],
                    ],
                ],
            ])
            tools.append([
                "type": "function",
                "function": [
                    "name": "search_files",
                    "description": "Search file names and UTF-8 file contents in the local workspace sandbox.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "query": ["type": "string", "description": "Keyword to search"],
                            "path": ["type": "string", "description": "Optional relative subdirectory"],
                        ],
                        "required": ["query"],
                    ],
                ],
            ])
            if allowWrite {
                tools.append([
                    "type": "function",
                    "function": [
                        "name": "write_file",
                        "description": "Create or overwrite a deliverable file in the local workspace sandbox (HTML, SVG, Markdown, CSV, code, JSON). Prefer write_file for complete web apps, charts, or documents.",
                        "parameters": [
                            "type": "object",
                            "properties": [
                                "path": ["type": "string", "description": "Relative file path e.g. earth.html"],
                                "content": ["type": "string"],
                            ],
                            "required": ["path", "content"],
                        ],
                    ],
                ])
                tools.append([
                    "type": "function",
                    "function": [
                        "name": "delete_file",
                        "description": "Delete a file or directory inside the local workspace sandbox.",
                        "parameters": [
                            "type": "object",
                            "properties": ["path": ["type": "string"]],
                            "required": ["path"],
                        ],
                    ],
                ])
            }
        }

        if taskMode.allowsNetworkTools && allowNetwork {
            tools.append([
                "type": "function",
                "function": [
                    "name": "http_get",
                    "description": "Fetch text or JSON content from a public HTTP/HTTPS URL.",
                    "parameters": [
                        "type": "object",
                        "properties": ["url": ["type": "string"]],
                        "required": ["url"],
                    ],
                ],
            ])
        }

        if taskMode.allowsMediaTools {
            if allowImage {
                tools.append([
                    "type": "function",
                    "function": [
                        "name": "generate_image",
                        "description": "Generate an image with the configured cloud image model and save it to the workspace.",
                        "parameters": [
                            "type": "object",
                            "properties": [
                                "prompt": ["type": "string", "description": "Detailed English image generation prompt"],
                                "size": ["type": "string", "description": "Optional size e.g. 1024x1024"],
                            ],
                            "required": ["prompt"],
                        ],
                    ],
                ])
            }
            if allowMusic {
                tools.append([
                    "type": "function",
                    "function": [
                        "name": "generate_music",
                        "description": "Generate a music track with the configured music API and save the audio file to the workspace.",
                        "parameters": [
                            "type": "object",
                            "properties": [
                                "prompt": ["type": "string", "description": "Style, mood, instruments description"],
                                "lyrics": ["type": "string", "description": "Optional song lyrics"],
                            ],
                            "required": ["prompt"],
                        ],
                    ],
                ])
            }
            if allowVideo {
                tools.append([
                    "type": "function",
                    "function": [
                        "name": "generate_video",
                        "description": "Generate a short video clip with the configured video API and save it to the workspace.",
                        "parameters": [
                            "type": "object",
                            "properties": [
                                "prompt": ["type": "string", "description": "Detailed video scene prompt"],
                            ],
                            "required": ["prompt"],
                        ],
                    ],
                ])
            }
        }

        if allowSystemActions && settings.allows(.action, mode: taskMode, allowWrite: allowWrite) {
            tools.append([
                "type": "function",
                "function": [
                    "name": "ios_system_action",
                    "description": "Invoke one of the enabled iOS system actions.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "action": [
                                "type": "string",
                                "enum": settings.enabledActions(allowNavigation: allowNavigation).map(\.rawValue),
                            ],
                            "title": ["type": "string", "description": "Event/reminder title, destination name, or Shortcut name"],
                            "notes": ["type": "string", "description": "Optional notes, share text, or Shortcut input"],
                            "iso_date": ["type": "string", "description": "Optional ISO-8601 start date for calendar/reminder"],
                        ],
                        "required": ["action", "title"],
                    ],
                ],
            ])
        }

        return tools
    }

    public static func toolsSchemaData(
        taskMode: ChatTaskMode,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool,
        allowMusic: Bool,
        allowVideo: Bool,
        allowSystemActions: Bool,
        hasBoundWorkspace: Bool = false,
        allowOfficeDocuments: Bool = false,
        allowPlaceSearch: Bool = false,
        allowWebSearch: Bool = false,
        allowNavigation: Bool = true,
        nativeCapabilities: NativeCapabilitySettings? = nil
    ) -> Data? {
        let arr = toolsSchema(
            taskMode: taskMode,
            allowWrite: allowWrite,
            allowNetwork: allowNetwork,
            allowImage: allowImage,
            allowMusic: allowMusic,
            allowVideo: allowVideo,
            allowSystemActions: allowSystemActions,
            hasBoundWorkspace: hasBoundWorkspace,
            allowOfficeDocuments: allowOfficeDocuments,
            allowPlaceSearch: allowPlaceSearch,
            allowWebSearch: allowWebSearch,
            allowNavigation: allowNavigation,
            nativeCapabilities: nativeCapabilities
        )
        guard !arr.isEmpty else { return nil }
        return try? JSONSerialization.data(withJSONObject: arr)
    }
}

public struct DetectedLocalDeliverable: Sendable, Equatable {
    public let fileName: String
    public let ext: String
    public let body: String

    public init(fileName: String, ext: String, body: String) {
        self.fileName = fileName
        self.ext = ext
        self.body = body
    }
}

/// Extracts delivered HTML/SVG/CSV/Word-HTML/code blocks (both fenced and bare HTML/SVG) and hides huge delivered HTML/SVG code walls
/// from chat bubbles, matching Android `LocalDelivery.kt`.
public enum LocalDeliveryExtractor {
    /// Pure detection pass: finds deliverable code/HTML/SVG blocks WITHOUT writing anything to disk,
    /// allowing callers to enforce `.readOnly` / `.ask` user approval before persisting into a bound workspace.
    public static func detectDeliverables(from markdown: String, messageId: String) -> [DetectedLocalDeliverable] {
        var found: [DetectedLocalDeliverable] = []
        let nsRange = NSRange(markdown.startIndex..<markdown.endIndex, in: markdown)

        if let regex = try? NSRegularExpression(pattern: #"```(html|svg|csv|tsv|doc|swift|python|py|json)\s*\n([\s\S]*?)```"#, options: [.caseInsensitive]) {
            let matches = regex.matches(in: markdown, range: nsRange)
            for (i, m) in matches.enumerated() {
                guard let langRange = Range(m.range(at: 1), in: markdown),
                      let bodyRange = Range(m.range(at: 2), in: markdown) else { continue }
                var ext = String(markdown[langRange]).lowercased()
                if ext == "python" { ext = "py" }
                let body = String(markdown[bodyRange])
                guard body.count >= 40 else { continue }
                let lowerBody = body.prefix(1000).lowercased()
                if ext == "html" && (lowerBody.contains("schemas-microsoft-com:office:word") || lowerBody.contains("word.document")) {
                    ext = "doc"
                }
                let baseName = deriveFileName(ext: ext, body: body, fallback: "deliver-\(messageId.prefix(6))-\(i + 1)")
                let fileName = "\(baseName).\(ext)"
                found.append(DetectedLocalDeliverable(fileName: fileName, ext: ext, body: body))
            }
        }

        // Bare <!DOCTYPE html>...</html> or <svg...>...</svg> fallback when not fenced
        if found.isEmpty {
            if let htmlRange = markdown.range(of: #"(?is)<!doctype\s+html[\s\S]*?</html>"#, options: .regularExpression) {
                let body = String(markdown[htmlRange])
                if body.count >= 80 {
                    let fileName = "\(deriveFileName(ext: "html", body: body, fallback: "page-\(messageId.prefix(6))")).html"
                    found.append(DetectedLocalDeliverable(fileName: fileName, ext: "html", body: body))
                }
            } else if let svgRange = markdown.range(of: #"(?is)<svg\b[\s\S]*?</svg>"#, options: .regularExpression) {
                let body = String(markdown[svgRange])
                if body.count >= 60 {
                    let fileName = "vector-\(messageId.prefix(6)).svg"
                    found.append(DetectedLocalDeliverable(fileName: fileName, ext: "svg", body: body))
                }
            }
        }
        return found
    }

    public static func writeDeliverables(_ items: [DetectedLocalDeliverable], to directory: URL) -> [DeliveredFile] {
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var files: [DeliveredFile] = []
        for item in items {
            let dest = directory.appendingPathComponent(item.fileName)
            try? Data(item.body.utf8).write(to: dest, options: .atomic)
            files.append(DeliveredFile(
                name: item.fileName,
                relativePath: item.fileName,
                sizeBytes: Int64(item.body.utf8.count),
                localURLString: dest.absoluteString,
                inlineContent: item.ext == "doc" ? nil : item.body
            ))
        }
        return files
    }

    public static func extract(from markdown: String, messageId: String, workspaceDir: URL) -> [DeliveredFile] {
        let detected = detectDeliverables(from: markdown, messageId: messageId)
        return writeDeliverables(detected, to: workspaceDir)
    }

    /// Strips delivered HTML/SVG code walls (> 220 chars) from visible assistant bubble text so users see clean prose + the grouped delivery card.
    public static func displayMarkdown(from raw: String, deliveredFiles: [DeliveredFile]) -> String {
        let hasVisualDelivery = deliveredFiles.contains { $0.kind == .html || $0.kind == .svg }
        guard hasVisualDelivery else { return raw }
        var cleaned = raw
        if let regex = try? NSRegularExpression(pattern: #"```(html|svg)\s*\n[\s\S]*?```"#, options: [.caseInsensitive]) {
            let ns = cleaned as NSString
            let matches = regex.matches(in: cleaned, range: NSRange(location: 0, length: ns.length)).reversed()
            for m in matches where m.range.length > 220 {
                if let r = Range(m.range, in: cleaned) {
                    cleaned.replaceSubrange(r, with: "")
                }
            }
        }
        if let bareHtml = cleaned.range(of: #"(?is)<!doctype\s+html[\s\S]*?</html>"#, options: .regularExpression),
           cleaned[bareHtml].count > 220 {
            cleaned.removeSubrange(bareHtml)
        }
        cleaned = cleaned.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? "已生成可预览交付文件，请点击下方卡片直接打开查看。" : cleaned
    }

    /// Extracts standard Markdown image references `![alt](https://...)` and `![alt](data:image/...)`
    /// emitted by multimodal chat models or server-side image generation tools.
    public static func extractMarkdownImageURLs(from markdown: String) -> [(alt: String, urlString: String)] {
        let pattern = #"!\[([^\]]*)\]\(((?:https?://|data:image/|file://)[^\s)]+)\)"#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: []) else { return [] }
        let nsRange = NSRange(markdown.startIndex..<markdown.endIndex, in: markdown)
        var results: [(String, String)] = []
        var seen = Set<String>()
        for match in regex.matches(in: markdown, range: nsRange) {
            guard let altRange = Range(match.range(at: 1), in: markdown),
                  let urlRange = Range(match.range(at: 2), in: markdown) else { continue }
            let alt = String(markdown[altRange]).trimmingCharacters(in: .whitespacesAndNewlines)
            let url = String(markdown[urlRange]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !url.isEmpty, seen.insert(url).inserted {
                results.append((alt, url))
            }
        }
        return results
    }

    /// Deterministic cache filename for a remote/data image URL so UI cards and workspace auto-save share the same disk cache.
    public static func imageCacheFileName(for urlString: String, defaultExt: String = "png") -> String {
        var hash: UInt64 = 14_695_981_039_346_656_037
        for byte in urlString.utf8 {
            hash ^= UInt64(byte)
            hash &*= 1_099_511_628_211
        }
        let hex = String(format: "%016llx", hash)
        let ext: String = {
            if let u = URL(string: urlString) {
                let e = u.pathExtension.lowercased()
                if ["png", "jpg", "jpeg", "webp", "gif", "heic"].contains(e) { return e }
            }
            if urlString.hasPrefix("data:image/jpeg") { return "jpg" }
            if urlString.hasPrefix("data:image/webp") { return "webp" }
            if urlString.hasPrefix("data:image/gif") { return "gif" }
            return defaultExt
        }()
        return "img-\(hex).\(ext)"
    }

    private static func deriveFileName(ext: String, body: String, fallback: String) -> String {
        if ext == "html",
           let match = body.range(of: #"(?is)<title>\s*([^<\n]{2,40}?)\s*</title>"#, options: .regularExpression) {
            let rawTitle = String(body[match])
                .replacingOccurrences(of: #"(?is)</?title>"#, with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let sanitized = rawTitle
                .replacingOccurrences(of: #"[/\\:*?"<>|]"#, with: "-", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !sanitized.isEmpty { return String(sanitized.prefix(32)) }
        }
        return fallback
    }
}

public final class BoundedHTTP: NSObject, URLSessionTaskDelegate {
    static func allowed(_ url: URL) -> Bool {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              let raw = url.host(percentEncoded: false) else { return false }
        let host = raw.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "[]."))
        guard !host.isEmpty, host != "localhost", !host.hasSuffix(".localhost") else { return false }
        var v4 = in_addr()
        if inet_aton(host, &v4) == 1 {
            let ip = UInt32(bigEndian: v4.s_addr)
            return ip != 0 && ip >> 24 != 127 && ip >> 16 != 0xa9fe
        }
        if host.contains(":") {
            var v6 = in6_addr()
            guard inet_pton(AF_INET6, host, &v6) == 1 else { return false }
            let bytes = withUnsafeBytes(of: v6) { Array($0) }
            if bytes[0] == 0xfe && bytes[1] & 0xc0 == 0x80 { return false }
            if bytes.prefix(10).allSatisfy({ $0 == 0 }),
               (bytes[10...11].elementsEqual([255, 255]) || bytes[10...11].elementsEqual([0, 0])) {
                return bytes[12] != 0 && bytes[12] != 127 && !bytes[12...13].elementsEqual([169, 254])
            }
        }
        return true
    }

    static func isCaptchaURL(_ url: URL) -> Bool {
        let host = (url.host ?? "").lowercased()
        let path = url.path.lowercased()
        return host.contains("captcha") || host.contains("wappass.") || path.contains("captcha") || path.contains("antispider")
    }

    public func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                           newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        guard let targetURL = request.url, Self.allowed(targetURL) else {
            completionHandler(nil)
            return
        }
        // Refuse silent redirects into search-engine CAPTCHA walls (e.g. http://qcaptcha.so.com/, m.sogou.com/captcha/, wappass.baidu.com)
        if Self.isCaptchaURL(targetURL) {
            completionHandler(nil)
            return
        }
        // Auto-upgrade http:// redirect targets to https:// so iOS ATS never blocks same-site downgrades
        if targetURL.scheme?.lowercased() == "http",
           var comps = URLComponents(url: targetURL, resolvingAgainstBaseURL: false) {
            comps.scheme = "https"
            if let upgraded = comps.url {
                var next = request
                next.url = upgraded
                completionHandler(next)
                return
            }
        }
        completionHandler(request)
    }

    private static let ephemeralSession: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.httpShouldSetCookies = false
        cfg.httpCookieAcceptPolicy = .never
        cfg.waitsForConnectivity = false
        cfg.timeoutIntervalForRequest = 15
        cfg.timeoutIntervalForResource = 30
        return URLSession(configuration: cfg)
    }()

    public static func read(_ request: URLRequest, limit: Int, image: Bool = false, ephemeral: Bool = false) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url, allowed(url) else { throw URLError(.unsupportedURL) }
        let session = ephemeral ? ephemeralSession : URLSession.shared
        let (bytes, response) = try await session.bytes(for: request, delegate: BoundedHTTP())
        defer { bytes.task.cancel() }
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        if image {
            guard (200..<300).contains(http.statusCode), http.mimeType?.hasPrefix("image/") == true,
                  http.expectedContentLength <= limit else { throw URLError(.badServerResponse) }
        }
        var data = Data()
        for try await byte in bytes {
            if data.count == limit { throw URLError(.dataLengthExceedsMaximum) }
            data.append(byte)
            if !image && data.count == limit { break }
        }
        return (data, http)
    }
}
