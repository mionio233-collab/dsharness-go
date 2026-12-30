import Foundation

public struct GoGlassPreset: Codable, Sendable, Equatable {
    public let variant: String
    public let ior: Double?
    public let refraction: Double?
    public let frost: Double?
    public let blurDp: Double?
    public let bevelDp: Double?
    public let dispersion: Double?
    public let specular: Double?
    public let rimLight: String?
    public let rimDark: String?
    public let rimOpacity: Double?
    public let tintLight: String?
    public let tintDark: String?
    public let tintAlpha: Double?
    public let saturation: Double?

    public init(
        variant: String = "clear",
        ior: Double? = nil,
        refraction: Double? = nil,
        frost: Double? = nil,
        blurDp: Double? = nil,
        bevelDp: Double? = nil,
        dispersion: Double? = nil,
        specular: Double? = nil,
        rimLight: String? = nil,
        rimDark: String? = nil,
        rimOpacity: Double? = nil,
        tintLight: String? = nil,
        tintDark: String? = nil,
        tintAlpha: Double? = nil,
        saturation: Double? = nil
    ) {
        self.variant = variant
        self.ior = ior
        self.refraction = refraction
        self.frost = frost
        self.blurDp = blurDp
        self.bevelDp = bevelDp
        self.dispersion = dispersion
        self.specular = specular
        self.rimLight = rimLight
        self.rimDark = rimDark
        self.rimOpacity = rimOpacity
        self.tintLight = tintLight
        self.tintDark = tintDark
        self.tintAlpha = tintAlpha
        self.saturation = saturation
    }
}

public struct GoComposerChip: Codable, Sendable, Equatable, Identifiable {
    public var id: String { label + ":" + prompt }
    public let label: String
    public let prompt: String
    public let icon: String?

    public init(label: String, prompt: String, icon: String? = nil) {
        self.label = label
        self.prompt = prompt
        self.icon = icon
    }
}

public struct GoTheme: Codable, Sendable, Equatable {
    public let lightAccent: String
    public let darkAccent: String

    public init(lightAccent: String, darkAccent: String) {
        self.lightAccent = lightAccent
        self.darkAccent = darkAccent
    }
}

public struct GoBackground: Codable, Sendable, Equatable {
    public let lightColor: String?
    public let darkColor: String?
    public let imageBase64: String?
    public let imageBase64Dark: String?
    public let opacity: Double?
    public let motion: String?
    public let allowLocalMedia: Bool?
}

public struct GoSpriteTrack: Codable, Sendable, Equatable {
    public let row: Int
    public let durations: [Int]
}

public struct GoSpriteSheet: Codable, Sendable, Equatable {
    public let columns: Int
    public let rows: Int
    public let idle: GoSpriteTrack
    public let working: GoSpriteTrack
    public let tapped: GoSpriteTrack
}

public struct GoPet: Codable, Sendable, Equatable {
    public let idle: [String]?
    public let working: [String]?
    public let tapped: [String]?
    public let imageBase64: String?
    public let sizeDp: Int?
    public let frameMillis: Int?
    public let spriteSheet: GoSpriteSheet?
    public let showDeepSeekBalance: Bool?
    public let packAsset: String?
    public let supportsDesktopOverlay: Bool?
}

public struct GoThinkingStatus: Codable, Sendable, Equatable {
    public let imageBase64: String
    public let columns: Int
    public let rows: Int
    public let frameDurations: [Int]
    public let labelTemplate: String
    public let sizeDp: Int?

    public init(
        imageBase64: String,
        columns: Int,
        rows: Int,
        frameDurations: [Int],
        labelTemplate: String,
        sizeDp: Int? = 80
    ) {
        self.imageBase64 = imageBase64
        self.columns = columns
        self.rows = rows
        self.frameDurations = frameDurations
        self.labelTemplate = labelTemplate
        self.sizeDp = sizeDp
    }

    public var effectiveSizeDp: Int {
        sizeDp ?? 80
    }

    public var totalDurationMillis: Int {
        max(1, frameDurations.reduce(0) { $0 + max(16, $1) })
    }

    public func label(duration: String) -> String {
        labelTemplate
            .replacingOccurrences(of: "{duration}", with: duration)
            .replacingOccurrences(of: "{elapsed}", with: duration)
    }

    /// Exact Android-parity (`GoThinkingStatus.frameAt`) frame resolver for smooth variable-FPS playback.
    public func frameAt(elapsedMillis: Int) -> Int {
        guard !frameDurations.isEmpty else { return 0 }
        let total = totalDurationMillis
        var remaining = ((elapsedMillis % total) + total) % total
        for (index, rawDuration) in frameDurations.enumerated() {
            let duration = max(16, rawDuration)
            if remaining < duration { return index }
            remaining -= duration
        }
        return 0
    }
}

/// Fail-closed portable plugin contract (`schemaVersion` 1–2) matching Android `GoPlugin.kt` & `dsh-go-plugins`.
public struct GoPlugin: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let version: Int?
    public let author: String
    public let description: String?
    public let minAppVersion: Int?
    public let theme: GoTheme?
    public let background: GoBackground?
    public let pet: GoPet?
    public let instructions: String?
    public let schemaVersion: Int?
    public let thinking: GoThinkingStatus?
    public let sourceUrl: String?
    public let licenseNotice: String?
    public let glassPreset: GoGlassPreset?
    public let composerChips: [GoComposerChip]?

    public var effectiveSchemaVersion: Int { schemaVersion ?? 1 }
    public var effectiveVersion: Int { version ?? 1 }

    public var capabilities: [String] {
        var result: [String] = []
        if theme != nil { result.append("主题") }
        if glassPreset != nil { result.append("液态玻璃材质") }
        if background != nil { result.append("聊天背景") }
        if pet != nil { result.append("互动桌宠") }
        if pet?.showDeepSeekBalance == true { result.append("DeepSeek 余额") }
        if instructions != nil { result.append("AI 技能") }
        if thinking != nil { result.append("思考动效") }
        if let chips = composerChips, !chips.isEmpty { result.append("快捷胶囊") }
        return result
    }
}

public enum GoPluginValidationError: Error, LocalizedError, Equatable {
    case message(String)
    public var errorDescription: String? {
        if case let .message(msg) = self { return msg }
        return nil
    }
}

public enum GoPluginCodec {
    public static let maxBytes = 4 * 1024 * 1024
    public static let currentAppVersion = 10100

    private static let idRegex = try! NSRegularExpression(pattern: #"^[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+$"#)
    private static let colorRegex = try! NSRegularExpression(pattern: #"^#[0-9a-fA-F]{6}$"#)
    private static let packAssetRegex = try! NSRegularExpression(pattern: #"^[a-z0-9][a-z0-9-]{1,40}$"#)
    private static let allowedIcons: Set<String> = ["sparkle", "code", "terminal", "search", "summary", "translate", "fix", "plan"]
    private static let allowedMotions: Set<String> = ["none", "rain", "bubbles", "scan", "drift"]
    private static let allowedRootKeys: Set<String> = [
        "id", "name", "version", "author", "description", "minAppVersion", "theme",
        "background", "pet", "instructions", "schemaVersion", "thinking",
        "sourceUrl", "licenseNotice", "glassPreset", "composerChips"
    ]

    public static func decode(_ text: String, appVersion: Int = currentAppVersion) throws -> GoPlugin {
        let data = Data(text.utf8)
        guard data.count <= maxBytes else {
            throw GoPluginValidationError.message("插件包超过 4 MB 限制")
        }
        // Fail closed on unknown root fields just like Android Kotlinx Serialization strict mode.
        guard let rawObj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw GoPluginValidationError.message("插件 JSON 格式无效")
        }
        let unknownKeys = Set(rawObj.keys).subtracting(allowedRootKeys)
        guard unknownKeys.isEmpty else {
            throw GoPluginValidationError.message("包含未受支持的字段：\(unknownKeys.sorted().joined(separator: ", "))")
        }
        let plugin: GoPlugin
        do {
            plugin = try JSONDecoder().decode(GoPlugin.self, from: data)
        } catch {
            throw GoPluginValidationError.message("插件字段解析失败：\(error.localizedDescription)")
        }

        let schema = plugin.effectiveSchemaVersion
        guard (1...2).contains(schema) else {
            throw GoPluginValidationError.message("不支持此插件协议版本（仅支持 schemaVersion 1–2）")
        }
        guard plugin.id.count <= 100, matches(idRegex, plugin.id) else {
            throw GoPluginValidationError.message("插件 ID 应为小写域名式名称，例如 dsh.pet.deepy.whale")
        }
        guard plugin.effectiveVersion > 0 else {
            throw GoPluginValidationError.message("插件版本号无效")
        }
        let minApp = plugin.minAppVersion ?? 10007
        guard (1...appVersion).contains(minApp) else {
            throw GoPluginValidationError.message("此插件需要更新版本的 App（minAppVersion=\(minApp)）")
        }
        guard !plugin.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, plugin.name.count <= 80 else {
            throw GoPluginValidationError.message("插件名称需为 1–80 个字符")
        }
        guard !plugin.author.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, plugin.author.count <= 100 else {
            throw GoPluginValidationError.message("插件作者需为 1–100 个字符")
        }
        if let desc = plugin.description, desc.count > 2000 {
            throw GoPluginValidationError.message("插件描述过长")
        }
        if let src = plugin.sourceUrl {
            guard src.count <= 500, let u = URL(string: src), u.scheme == "https", u.host != nil, u.user == nil else {
                throw GoPluginValidationError.message("来源地址必须为 HTTPS")
            }
        }
        guard !plugin.capabilities.isEmpty else {
            throw GoPluginValidationError.message("插件必须包含至少一种扩展能力")
        }
        if let thinking = plugin.thinking {
            let maxGridSide = (plugin.minAppVersion ?? 10011) >= 10011 ? 16 : 8
            let minFrameMillis = (plugin.minAppVersion ?? 10011) >= 10011 ? 30 : 60
            guard (1...maxGridSide).contains(thinking.columns),
                  (1...maxGridSide).contains(thinking.rows),
                  (2...(thinking.columns * thinking.rows)).contains(thinking.frameDurations.count),
                  thinking.frameDurations.allSatisfy({ (minFrameMillis...2000).contains($0) }),
                  (48...120).contains(thinking.effectiveSizeDp) else {
                throw GoPluginValidationError.message("思考动画网格、帧时长或尺寸无效")
            }
            guard !thinking.imageBase64.isEmpty, thinking.imageBase64.count <= 3 * 1024 * 1024 else {
                throw GoPluginValidationError.message("思考动画图片编码需为 1–3 MB")
            }
            let tmpl = thinking.labelTemplate
            let placeholderCount = tmpl.components(separatedBy: "{duration}").count - 1
            let hasControl = tmpl.unicodeScalars.contains { CharacterSet.controlCharacters.contains($0) }
            guard (1...120).contains(tmpl.count), placeholderCount == 1, !hasControl else {
                throw GoPluginValidationError.message("思考文案需包含一次 {duration}，且不含控制字符")
            }
        }
        if let theme = plugin.theme {
            guard matches(colorRegex, theme.lightAccent), matches(colorRegex, theme.darkAccent) else {
                throw GoPluginValidationError.message("主题色须为 #RRGGBB")
            }
        }
        if let bg = plugin.background {
            if let lc = bg.lightColor, !matches(colorRegex, lc) { throw GoPluginValidationError.message("浅色背景色无效") }
            if let dc = bg.darkColor, !matches(colorRegex, dc) { throw GoPluginValidationError.message("深色背景色无效") }
            if let op = bg.opacity, !(0.0...0.4).contains(op) { throw GoPluginValidationError.message("背景透明度需在 0–0.4") }
            if let motion = bg.motion, !allowedMotions.contains(motion) { throw GoPluginValidationError.message("动态背景效果无效") }
        }
        if let pet = plugin.pet {
            if let size = pet.sizeDp, !(40...120).contains(size) { throw GoPluginValidationError.message("宠物尺寸超出 40–120 范围") }
            if let ms = pet.frameMillis, !(200...5000).contains(ms) { throw GoPluginValidationError.message("宠物帧时长超出范围") }
            if let pack = pet.packAsset, !matches(packAssetRegex, pack) { throw GoPluginValidationError.message("宠物素材包 ID 格式无效") }
        }
        if let inst = plugin.instructions {
            guard !inst.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, inst.count <= 12_000 else {
                throw GoPluginValidationError.message("技能内容需为 1–12000 个字符")
            }
        }
        if let g = plugin.glassPreset {
            guard schema >= 2 else { throw GoPluginValidationError.message("自定义玻璃材质预设需要 schemaVersion = 2") }
            guard g.variant == "clear" || g.variant == "tinted" else { throw GoPluginValidationError.message("玻璃变体须为 clear 或 tinted") }
            if let ior = g.ior, !(1.0...2.0).contains(ior) { throw GoPluginValidationError.message("折射率 ior 需在 1.0–2.0 之间") }
            if let ref = g.refraction, !(0.0...1.0).contains(ref) { throw GoPluginValidationError.message("折射强度需在 0–1 之间") }
            if let fr = g.frost, !(0.0...1.0).contains(fr) { throw GoPluginValidationError.message("磨砂强度需在 0–1 之间") }
            if let blur = g.blurDp, !(0.0...48.0).contains(blur) { throw GoPluginValidationError.message("模糊半径需在 0–48 之间") }
            if let bevel = g.bevelDp, !(2.0...28.0).contains(bevel) { throw GoPluginValidationError.message("倒角半径需在 2–28 之间") }
            if let disp = g.dispersion, !(0.0...0.05).contains(disp) { throw GoPluginValidationError.message("色散强度需在 0–0.05 之间") }
            if let spec = g.specular, !(0.0...1.0).contains(spec) { throw GoPluginValidationError.message("高光强度需在 0–1 之间") }
            if let rimOp = g.rimOpacity, !(0.0...1.0).contains(rimOp) { throw GoPluginValidationError.message("边缘高光透明度需在 0–1 之间") }
            if let ta = g.tintAlpha, !(0.15...0.95).contains(ta) { throw GoPluginValidationError.message("着色透明度需在 0.15–0.95 之间") }
            if let sat = g.saturation, !(0.6...2.0).contains(sat) { throw GoPluginValidationError.message("饱和度增益需在 0.6–2.0 之间") }
            for hex in [g.rimLight, g.rimDark, g.tintLight, g.tintDark].compactMap({ $0 }) {
                guard matches(colorRegex, hex) else { throw GoPluginValidationError.message("玻璃高光或底色须为 #RRGGBB") }
            }
        }
        if let chips = plugin.composerChips {
            guard schema >= 2 else { throw GoPluginValidationError.message("快捷胶囊需要 schemaVersion = 2") }
            guard (1...8).contains(chips.count) else { throw GoPluginValidationError.message("快捷胶囊数量需为 1–8 个") }
            for chip in chips {
                guard !chip.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                      chip.label.count <= 24, !chip.label.contains("\n") else {
                    throw GoPluginValidationError.message("胶囊标题需为 1–24 个单行字符")
                }
                guard !chip.prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                      chip.prompt.count <= 2000 else {
                    throw GoPluginValidationError.message("胶囊提示词需为 1–2000 个字符")
                }
                if let icon = chip.icon, !allowedIcons.contains(icon) {
                    throw GoPluginValidationError.message("不支持的胶囊图标：\(icon)")
                }
            }
        }

        return plugin
    }

    private static func matches(_ regex: NSRegularExpression, _ value: String) -> Bool {
        let range = NSRange(value.startIndex..<value.endIndex, in: value)
        return regex.firstMatch(in: value, options: [], range: range) != nil
    }
}
