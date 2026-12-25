import Foundation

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
        let clean = relative.trimmingCharacters(in: .whitespacesAndNewlines)
        let candidate = (clean.isEmpty || clean == ".")
            ? base
            : base.appendingPathComponent(clean).resolvingSymlinksInPath().standardizedFileURL
        let basePath = base.path.hasSuffix("/") ? base.path : base.path + "/"
        guard candidate.path == base.path || candidate.path.hasPrefix(basePath) else {
            throw NSError(domain: "DSHSandbox", code: 403, userInfo: [NSLocalizedDescriptionKey: "path escapes sandbox: \(relative)"])
        }
        return candidate
    }

    public func requiresUserApproval(toolName: String, permission: LocalPermissionMode) -> Bool {
        switch permission {
        case .readOnly:
            return false // blocked outright
        case .ask:
            return toolName == "write_file" || toolName == "delete_file" || toolName == "http_get" || toolName == "ios_system_action"
        case .auto:
            return toolName == "delete_file"
        case .fullAccess:
            return false
        }
    }

    public func isBlockedByReadOnly(toolName: String, permission: LocalPermissionMode) -> Bool {
        guard permission == .readOnly else { return false }
        return toolName == "write_file" || toolName == "delete_file" || toolName == "http_get" || toolName == "ios_system_action"
    }

    public func executeTool(name: String, argumentsJSON: String, permission: LocalPermissionMode) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let args = (try? JSONSerialization.jsonObject(with: Data(argumentsJSON.utf8)) as? [String: Any]) ?? [:]
        switch name {
        case "list_files":
            do {
                let rel = (args["path"] as? String) ?? ""
                let dir = try resolveSafePath(rel)
                let items = try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.isDirectoryKey, .fileSizeKey], options: [.skipsHiddenFiles])
                if items.isEmpty { return ("(empty directory)", nil, true) }
                let lines = items.sorted { $0.lastPathComponent < $1.lastPathComponent }.map { u -> String in
                    let rv = try? u.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey])
                    let isDir = rv?.isDirectory == true
                    let size = rv?.fileSize ?? 0
                    return isDir ? "[dir]  \(u.lastPathComponent)/" : "[file] \(u.lastPathComponent) (\(size) B)"
                }
                return (lines.joined(separator: "\n"), nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "read_file":
            do {
                let rel = (args["path"] as? String) ?? ""
                let file = try resolveSafePath(rel)
                let text = try String(contentsOf: file, encoding: .utf8)
                return (String(text.prefix(20_000)), nil, true)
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
                        let isDir = (try? next.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                        if isDir { continue }
                        let relPath = next.resolvingSymlinksInPath().standardizedFileURL.path
                            .replacingOccurrences(of: basePath + "/", with: "")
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

        case "http_get":
            guard permission != .readOnly else {
                return ("error: ReadOnly mode blocks network requests.", nil, false)
            }
            do {
                let urlStr = (args["url"] as? String) ?? ""
                guard let url = URL(string: urlStr), (url.scheme == "https" || url.scheme == "http") else {
                    return ("error: invalid URL", nil, false)
                }
                var req = URLRequest(url: url)
                req.timeoutInterval = 15
                let (data, resp) = try await URLSession.shared.data(for: req)
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                let body = String(data: data.prefix(12_000), encoding: .utf8) ?? "(binary \(data.count) B)"
                return ("HTTP \(code)\n\(body)", nil, (200..<400).contains(code))
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        default:
            return ("error: unknown tool \(name)", nil, false)
        }
    }

    /// Executes interactive commands inside the iOS Workbench Built-in Terminal, respecting working directory and permission mode.
    public func runTerminalCommand(
        _ rawCommand: String,
        currentSubpath: String = "",
        permission: LocalPermissionMode = .auto
    ) async -> (output: String, isError: Bool, newSubpath: String) {
        let trimmed = rawCommand.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return ("", false, currentSubpath) }
        let parts = trimmed.split(separator: " ", maxSplits: 2, omittingEmptySubsequences: true).map(String.init)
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
            let res = await executeTool(name: "list_files", argumentsJSON: #"{"path":"\#(target)"}"#, permission: permission)
            return (res.output, !res.succeeded, currentSubpath)
        case "cat":
            guard parts.count > 1 else { return ("用法: cat <file>", true, currentSubpath) }
            let target = joinedPath(parts[1])
            let res = await executeTool(name: "read_file", argumentsJSON: #"{"path":"\#(target)"}"#, permission: permission)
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
                        let rel = u.resolvingSymlinksInPath().standardizedFileURL.path
                            .replacingOccurrences(of: basePath + "/", with: "")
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
                    try Data().write(to: file)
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
            let res = await executeTool(name: "delete_file", argumentsJSON: #"{"path":"\#(target)"}"#, permission: permission)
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

    /// Whitelisted OpenAI function-calling schemas filtered by active ChatTaskMode, permission policy, multimodal readiness, and system tools toggle.
    public static func toolsSchema(
        taskMode: ChatTaskMode,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool,
        allowMusic: Bool,
        allowVideo: Bool,
        allowSystemActions: Bool
    ) -> [[String: Any]] {
        guard taskMode.allowsTools else { return [] }
        var tools: [[String: Any]] = []

        if taskMode.allowsWorkspaceTools {
            tools.append([
                "type": "function",
                "function": [
                    "name": "list_files",
                    "description": "List files and folders inside the local iOS workspace sandbox.",
                    "parameters": [
                        "type": "object",
                        "properties": ["path": ["type": "string", "description": "Relative directory path (empty for root)"]],
                    ],
                ],
            ])
            tools.append([
                "type": "function",
                "function": [
                    "name": "read_file",
                    "description": "Read a UTF-8 text or code file inside the local workspace sandbox.",
                    "parameters": [
                        "type": "object",
                        "properties": ["path": ["type": "string"]],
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

        if taskMode.allowsSystemActions && allowSystemActions {
            tools.append([
                "type": "function",
                "function": [
                    "name": "ios_system_action",
                    "description": "Invoke an iOS native system capability: create_calendar_event, create_reminder, navigate_maps, share_text, or run_shortcut.",
                    "parameters": [
                        "type": "object",
                        "properties": [
                            "action": [
                                "type": "string",
                                "enum": ["create_calendar_event", "create_reminder", "navigate_maps", "share_text", "run_shortcut"],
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
        allowSystemActions: Bool
    ) -> Data? {
        let arr = toolsSchema(
            taskMode: taskMode,
            allowWrite: allowWrite,
            allowNetwork: allowNetwork,
            allowImage: allowImage,
            allowMusic: allowMusic,
            allowVideo: allowVideo,
            allowSystemActions: allowSystemActions
        )
        guard !arr.isEmpty else { return nil }
        return try? JSONSerialization.data(withJSONObject: arr)
    }
}

/// Extracts delivered HTML/SVG/CSV/code blocks (both fenced and bare HTML/SVG) and hides huge delivered HTML/SVG code walls
/// from chat bubbles, matching Android `LocalDelivery.kt`.
public enum LocalDeliveryExtractor {
    public static func extract(from markdown: String, messageId: String, workspaceDir: URL) -> [DeliveredFile] {
        var files: [DeliveredFile] = []
        let nsRange = NSRange(markdown.startIndex..<markdown.endIndex, in: markdown)

        if let regex = try? NSRegularExpression(pattern: #"```(html|svg|csv|swift|python|py|json)\s*\n([\s\S]*?)```"#, options: [.caseInsensitive]) {
            let matches = regex.matches(in: markdown, range: nsRange)
            for (i, m) in matches.enumerated() {
                guard let langRange = Range(m.range(at: 1), in: markdown),
                      let bodyRange = Range(m.range(at: 2), in: markdown) else { continue }
                var ext = String(markdown[langRange]).lowercased()
                if ext == "python" { ext = "py" }
                let body = String(markdown[bodyRange])
                guard body.count >= 40 else { continue }
                let baseName = deriveFileName(ext: ext, body: body, fallback: "deliver-\(messageId.prefix(6))-\(i + 1)")
                let fileName = "\(baseName).\(ext)"
                let dest = workspaceDir.appendingPathComponent(fileName)
                try? Data(body.utf8).write(to: dest, options: .atomic)
                files.append(DeliveredFile(
                    name: fileName,
                    relativePath: fileName,
                    sizeBytes: Int64(body.utf8.count),
                    localURLString: dest.absoluteString,
                    inlineContent: body
                ))
            }
        }

        // Bare <!DOCTYPE html>...</html> or <svg...>...</svg> fallback when not fenced
        if files.isEmpty {
            if let htmlRange = markdown.range(of: #"(?is)<!doctype\s+html[\s\S]*?</html>"#, options: .regularExpression) {
                let body = String(markdown[htmlRange])
                if body.count >= 80 {
                    let fileName = "\(deriveFileName(ext: "html", body: body, fallback: "page-\(messageId.prefix(6))")).html"
                    let dest = workspaceDir.appendingPathComponent(fileName)
                    try? Data(body.utf8).write(to: dest, options: .atomic)
                    files.append(DeliveredFile(name: fileName, relativePath: fileName, sizeBytes: Int64(body.utf8.count), localURLString: dest.absoluteString, inlineContent: body))
                }
            } else if let svgRange = markdown.range(of: #"(?is)<svg\b[\s\S]*?</svg>"#, options: .regularExpression) {
                let body = String(markdown[svgRange])
                if body.count >= 60 {
                    let fileName = "vector-\(messageId.prefix(6)).svg"
                    let dest = workspaceDir.appendingPathComponent(fileName)
                    try? Data(body.utf8).write(to: dest, options: .atomic)
                    files.append(DeliveredFile(name: fileName, relativePath: fileName, sizeBytes: Int64(body.utf8.count), localURLString: dest.absoluteString, inlineContent: body))
                }
            }
        }
        return files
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
