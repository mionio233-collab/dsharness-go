// Synced from design-tokens/glass-tokens.json and shared-core DswGlassDesignTokens.kt.
// Maps 1:1 to SwiftUI iOS 26+ `.glassEffect()` and iOS 18–25 translucent fallback.
import Foundation

public enum DswGlassVariant: String, Codable, Sendable, CaseIterable {
    case clear
    case tinted
}

public enum GlassIntensityPreference: String, Codable, Sendable, CaseIterable, Identifiable {
    case light = "light"
    case balanced = "balanced"
    case frosted = "frosted"

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .light: return "轻透"
        case .balanced: return "均衡"
        case .frosted: return "浓雾磨砂"
        }
    }

    public var blurMultiplier: Double {
        switch self {
        case .light: return 0.72
        case .balanced: return 1.0
        case .frosted: return 1.42
        }
    }

    public var tintDelta: Double {
        switch self {
        case .light: return -0.10
        case .balanced: return 0.0
        case .frosted: return 0.14
        }
    }
}

public enum FeatureTileIconStyle: String, Codable, Sendable, CaseIterable, Identifiable {
    case flatDuotone = "flat_duotone"
    case minimalGeometric = "minimal_geometric"
    case glassGradient = "glass_gradient"

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .flatDuotone: return "扁平双色"
        case .minimalGeometric: return "极简几何"
        case .glassGradient: return "玻璃渐变"
        }
    }
}

public struct DswGlassMaterialSpec: Codable, Sendable, Equatable {
    public let variant: DswGlassVariant
    public let blurPt: Double
    public let bevelPt: Double
    public let ior: Double
    public let dispersion: Double
    public let rimOpacityLight: Double
    public let rimOpacityDark: Double
    public let specularLight: Double
    public let specularDark: Double
    public let tintAlphaLight: Double
    public let tintAlphaDark: Double
    public let saturation: Double
    public let cornerRadiusPt: Double

    public init(
        variant: DswGlassVariant,
        blurPt: Double,
        bevelPt: Double,
        ior: Double,
        dispersion: Double,
        rimOpacityLight: Double,
        rimOpacityDark: Double,
        specularLight: Double,
        specularDark: Double,
        tintAlphaLight: Double,
        tintAlphaDark: Double,
        saturation: Double,
        cornerRadiusPt: Double
    ) {
        self.variant = variant
        self.blurPt = blurPt
        self.bevelPt = bevelPt
        self.ior = ior
        self.dispersion = dispersion
        self.rimOpacityLight = rimOpacityLight
        self.rimOpacityDark = rimOpacityDark
        self.specularLight = specularLight
        self.specularDark = specularDark
        self.tintAlphaLight = tintAlphaLight
        self.tintAlphaDark = tintAlphaDark
        self.saturation = saturation
        self.cornerRadiusPt = cornerRadiusPt
    }

    public func applying(_ override: GoGlassPreset?) -> DswGlassMaterialSpec {
        guard let override else { return self }
        let resolvedVariant = DswGlassVariant(rawValue: override.variant.lowercased()) ?? variant
        let resolvedBlur: Double
        if let blurDp = override.blurDp {
            resolvedBlur = blurDp
        } else if let frost = override.frost {
            resolvedBlur = 6.0 + frost * 26.0
        } else {
            resolvedBlur = blurPt
        }
        let resolvedIor: Double
        if let iorVal = override.ior {
            resolvedIor = iorVal
        } else if let refraction = override.refraction {
            resolvedIor = 1.12 + refraction * 0.68
        } else {
            resolvedIor = ior
        }
        return DswGlassMaterialSpec(
            variant: resolvedVariant,
            blurPt: resolvedBlur,
            bevelPt: override.bevelDp ?? bevelPt,
            ior: resolvedIor,
            dispersion: override.dispersion ?? dispersion,
            rimOpacityLight: override.rimOpacity ?? rimOpacityLight,
            rimOpacityDark: override.rimOpacity.map { min(1.0, $0 * 0.72) } ?? rimOpacityDark,
            specularLight: override.specular ?? specularLight,
            specularDark: override.specular.map { min(1.0, $0 * 0.78) } ?? specularDark,
            tintAlphaLight: override.tintAlpha ?? tintAlphaLight,
            tintAlphaDark: override.tintAlpha.map { max(0.16, $0 * 0.68) } ?? tintAlphaDark,
            saturation: override.saturation ?? saturation,
            cornerRadiusPt: cornerRadiusPt
        )
    }

    public func resolved(
        theme: AppVisualTheme,
        intensity: GlassIntensityPreference = .balanced,
        pluginOverride: GoGlassPreset? = nil
    ) -> DswGlassMaterialSpec {
        let base = applying(theme.builtInPresetOverride).applying(pluginOverride)
        return DswGlassMaterialSpec(
            variant: base.variant,
            blurPt: max(4, base.blurPt * intensity.blurMultiplier),
            bevelPt: base.bevelPt,
            ior: base.ior,
            dispersion: base.dispersion,
            rimOpacityLight: min(1.0, max(0.25, base.rimOpacityLight)),
            rimOpacityDark: min(1.0, max(0.22, base.rimOpacityDark)),
            specularLight: base.specularLight,
            specularDark: base.specularDark,
            tintAlphaLight: min(0.95, max(0.14, base.tintAlphaLight + intensity.tintDelta)),
            tintAlphaDark: min(0.92, max(0.14, base.tintAlphaDark + intensity.tintDelta * 0.85)),
            saturation: base.saturation,
            cornerRadiusPt: base.cornerRadiusPt
        )
    }
}

public struct DswSpringSpec: Sendable, Equatable {
    public let stiffness: Double
    public let dampingRatio: Double

    public init(stiffness: Double, dampingRatio: Double) {
        self.stiffness = stiffness
        self.dampingRatio = dampingRatio
    }

    public var response: Double {
        let omega = sqrt(max(1.0, stiffness))
        return (2.0 * Double.pi) / omega
    }
}

public enum DswGlassTokens {
    public static let chrome = DswGlassMaterialSpec(
        variant: .clear, blurPt: 12.0, bevelPt: 14.0, ior: 1.48, dispersion: 0.02,
        rimOpacityLight: 0.88, rimOpacityDark: 0.56, specularLight: 0.78, specularDark: 0.64,
        tintAlphaLight: 0.24, tintAlphaDark: 0.18, saturation: 1.32, cornerRadiusPt: 28.0
    )
    public static let floating = DswGlassMaterialSpec(
        variant: .clear, blurPt: 16.0, bevelPt: 18.0, ior: 1.52, dispersion: 0.024,
        rimOpacityLight: 0.92, rimOpacityDark: 0.62, specularLight: 0.84, specularDark: 0.68,
        tintAlphaLight: 0.48, tintAlphaDark: 0.28, saturation: 1.44, cornerRadiusPt: 28.0
    )
    public static let card = DswGlassMaterialSpec(
        variant: .tinted, blurPt: 14.0, bevelPt: 11.0, ior: 1.36, dispersion: 0.01,
        rimOpacityLight: 0.78, rimOpacityDark: 0.44, specularLight: 0.56, specularDark: 0.44,
        tintAlphaLight: 0.62, tintAlphaDark: 0.34, saturation: 1.24, cornerRadiusPt: 20.0
    )
    public static let sheet = DswGlassMaterialSpec(
        variant: .tinted, blurPt: 28.0, bevelPt: 14.0, ior: 1.34, dispersion: 0.008,
        rimOpacityLight: 0.74, rimOpacityDark: 0.42, specularLight: 0.50, specularDark: 0.38,
        tintAlphaLight: 0.88, tintAlphaDark: 0.82, saturation: 1.22, cornerRadiusPt: 28.0
    )
    public static let pill = DswGlassMaterialSpec(
        variant: .clear, blurPt: 10.0, bevelPt: 14.0, ior: 1.50, dispersion: 0.022,
        rimOpacityLight: 0.90, rimOpacityDark: 0.58, specularLight: 0.80, specularDark: 0.66,
        tintAlphaLight: 0.46, tintAlphaDark: 0.26, saturation: 1.40, cornerRadiusPt: 100.0
    )

    public static let pressSpring = DswSpringSpec(stiffness: 520.0, dampingRatio: 0.64)
    public static let lensTravelSpring = DswSpringSpec(stiffness: 380.0, dampingRatio: 0.74)
    public static let mergeSpring = DswSpringSpec(stiffness: 320.0, dampingRatio: 0.72)
    public static let dragReturnSpring = DswSpringSpec(stiffness: 420.0, dampingRatio: 0.60)
}

/// 5 Built-in Visual Themes matching Android `DswBuiltInThemes.all` (`ThemePickerSheet.kt`).
public enum AppVisualTheme: String, Codable, Sendable, CaseIterable, Identifiable {
    case liquidClear = "liquid_clear"
    case liquidAurora = "liquid_aurora"
    case obsidianOptical = "obsidian_optical"
    case glacierFrosted = "glacier_frosted"
    case classicMinimal = "classic_minimal"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .liquidClear: return "液态玻璃 · 澄澈"
        case .liquidAurora: return "极光琉璃"
        case .obsidianOptical: return "黑曜光学"
        case .glacierFrosted: return "冰川磨砂"
        case .classicMinimal: return "经典极简"
        }
    }

    public var tagLabel: String {
        switch self {
        case .liquidClear: return "默认"
        case .liquidAurora: return "虹彩折射"
        case .obsidianOptical: return "开发者"
        case .glacierFrosted: return "高可读"
        case .classicMinimal: return "极简平面"
        }
    }

    public var subtitle: String {
        switch self {
        case .liquidClear: return "默认光学折射、通透纯白与深渊冷光"
        case .liquidAurora: return "强色散虹彩边缘与极光呼吸折射"
        case .obsidianOptical: return "低饱和墨镜质感，专注代码与终端"
        case .glacierFrosted: return "更厚实的磨砂雾面，文字清晰易读"
        case .classicMinimal: return "零玻璃折射、纯色高对比与省电"
        }
    }

    public var isLiquidGlass: Bool { self != .classicMinimal }

    public var builtInPresetOverride: GoGlassPreset? {
        switch self {
        case .liquidClear:
            return nil
        case .liquidAurora:
            return GoGlassPreset(variant: "clear", ior: 1.62, blurDp: 18, bevelDp: 18, dispersion: 0.042, specular: 0.88, rimOpacity: 0.94, tintAlpha: 0.36, saturation: 1.55)
        case .obsidianOptical:
            return GoGlassPreset(variant: "tinted", ior: 1.38, blurDp: 16, bevelDp: 12, dispersion: 0.012, specular: 0.62, rimOpacity: 0.72, tintAlpha: 0.56, saturation: 1.08)
        case .glacierFrosted:
            return GoGlassPreset(variant: "tinted", ior: 1.30, blurDp: 26, bevelDp: 14, dispersion: 0.008, specular: 0.64, rimOpacity: 0.84, tintAlpha: 0.72, saturation: 1.18)
        case .classicMinimal:
            return nil
        }
    }

    public init(from decoder: Decoder) throws {
        let raw = (try? decoder.singleValueContainer().decode(String.self)) ?? "liquid_clear"
        self = AppVisualTheme(rawValue: raw) ?? .liquidClear
    }
}

public enum AppColorSchemePreference: String, Codable, Sendable, CaseIterable, Identifiable {
    case system
    case light
    case dark

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色"
        case .dark: return "深色"
        }
    }
}

public enum OfficialAppIcon: String, Codable, Sendable, CaseIterable, Identifiable {
    case mist = "AppIconMist"
    case night = "AppIconNight"
    case ink = "AppIconInk"
    case frost = "AppIconFrost"

    public var id: String { rawValue }

    public var alternateIconName: String? {
        self == .mist ? nil : rawValue
    }

    public var label: String {
        switch self {
        case .mist: return "雾蓝跃鲸"
        case .night: return "夜海深蓝"
        case .ink: return "石墨暗夜"
        case .frost: return "霜白极光"
        }
    }
}
