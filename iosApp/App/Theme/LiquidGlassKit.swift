import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

public extension Color {
    init(dsh rgb: DshRGB) {
        self.init(.sRGB, red: rgb.r, green: rgb.g, blue: rgb.b, opacity: rgb.a)
    }

    init(hex: UInt32, alpha: Double = 1.0) {
        self.init(dsh: DshRGB(hex: hex, alpha: alpha))
    }
}

public extension DswSpringSpec {
    var swiftUIAnimation: Animation {
        .spring(response: response, dampingFraction: dampingRatio)
    }
}

/// Minimalist two-line menu icon matching Android `DshChatChrome.kt` (`=`).
struct DshTwoLineMenuIcon: View {
    var body: some View {
        Image(systemName: "equal")
            .font(.system(size: 16, weight: .semibold))
    }
}

/// Adaptive Apple Liquid Glass backdrop canvas:
/// - Light: pure porcelain-white canvas with soft bottom-right sky-blue refractive halo (matching Android `20_apple_glass_hero_light.png`).
/// - Dark: deep obsidian-sapphire abyss (`#060A14` -> `#0C172B`) with rich cold aurora depth (matching Android `21_apple_glass_hero_dark.png`).
/// - Plugin Runtime: renders active `GoBackground` image/color/motion overlay when enabled!
struct DshAuroraBackdrop: View {
    let theme: AppVisualTheme
    let accent: DshAccent
    var pluginBackground: GoBackground? = nil
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let dark = colorScheme == .dark
        ZStack {
            if theme.isLiquidGlass {
                switch theme {
                case .obsidianOptical:
                    LinearGradient(
                        colors: dark ? [Color(hex: 0x05070B), Color(hex: 0x0D111A)] : [Color(hex: 0xF4F6FA), Color(hex: 0xE8EDF6)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                case .glacierFrosted:
                    LinearGradient(
                        colors: dark ? [Color(hex: 0x09111E), Color(hex: 0x101E34)] : [Color(hex: 0xF5F9FF), Color(hex: 0xE6F0FC)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                case .liquidAurora:
                    LinearGradient(
                        colors: dark ? [Color(hex: 0x050914), Color(hex: 0x0B152C)] : [Color(hex: 0xFAFCFF), Color(hex: 0xECF3FF)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                default:
                    // liquidClear default: pure crisp light / deep abyss dark
                    LinearGradient(
                        colors: dark ? [Color(hex: 0x050811), Color(hex: 0x091326)] : [Color(hex: 0xFFFFFF), Color(hex: 0xF3F7FF)],
                        startPoint: .top,
                        endPoint: .bottomTrailing
                    )
                }

                // Calibrated refractive aurora orbs (bottom-right primary halo matching Android 20/21)
                GeometryReader { geo in
                    let topOpacity = theme == .liquidAurora ? (dark ? 0.28 : 0.24) : (dark ? 0.16 : 0.12)
                    let bottomOpacity = theme == .liquidAurora ? (dark ? 0.36 : 0.34) : (dark ? 0.28 : 0.24)

                    Circle()
                        .fill(Color(dsh: accent.glowColor(dark: dark)).opacity(topOpacity))
                        .frame(width: geo.size.width * 0.85, height: geo.size.width * 0.85)
                        .blur(radius: 95)
                        .offset(x: -geo.size.width * 0.28, y: -geo.size.height * 0.20)

                    Circle()
                        .fill(Color(dsh: accent.seedColor(dark: dark)).opacity(bottomOpacity))
                        .frame(width: geo.size.width * 0.96, height: geo.size.width * 0.96)
                        .blur(radius: 105)
                        .offset(x: geo.size.width * 0.26, y: geo.size.height * 0.54)

                    if theme == .liquidAurora {
                        Circle()
                            .fill(Color(hex: 0x7C3AED).opacity(dark ? 0.20 : 0.14))
                            .frame(width: geo.size.width * 0.65, height: geo.size.width * 0.65)
                            .blur(radius: 90)
                            .offset(x: geo.size.width * 0.42, y: geo.size.height * 0.08)
                    }
                }
            } else {
                (dark ? Color(hex: 0x0D1017) : Color(hex: 0xF7F8FA))
            }

            // Active Plugin Background Layer (GoBackground)
            if let bg = pluginBackground {
                pluginBackgroundOverlay(bg, dark: dark)
            }
        }
        .ignoresSafeArea()
    }

    @ViewBuilder
    private func pluginBackgroundOverlay(_ bg: GoBackground, dark: Bool) -> some View {
        let opacity = bg.opacity ?? 0.32
        ZStack {
            if let colorHex = (dark ? bg.darkColor : bg.lightColor) ?? bg.lightColor,
               let rgb = DshRGB(hexString: colorHex) {
                Color(dsh: rgb).opacity(min(0.85, max(0.12, opacity)))
            }
            #if canImport(UIKit)
            let b64 = (dark ? bg.imageBase64Dark : bg.imageBase64) ?? bg.imageBase64 ?? bg.imageBase64Dark
            if let uiImg = DshWallpaperImageCache.shared.image(for: b64) {
                Color.clear
                    .overlay(
                        Image(uiImage: uiImg)
                            .resizable()
                            .scaledToFill()
                            .opacity(min(0.82, max(0.18, opacity)))
                    )
                    .clipped()
                    .allowsHitTesting(false)
                // Soft veil preserves crisp text contrast over rich wallpaper artwork
                (dark ? Color(hex: 0x050811) : Color.white)
                    .opacity(dark ? 0.30 : 0.24)
                    .allowsHitTesting(false)
            }
            #endif
            if let motion = bg.motion?.lowercased(), motion.contains("rain") {
                RainAmbientLayer(dark: dark).opacity(0.35)
            }
        }
        .clipped()
    }
}

#if canImport(UIKit)
private final class DshWallpaperImageCache: @unchecked Sendable {
    static let shared = DshWallpaperImageCache()
    private let cache = NSCache<NSString, UIImage>()

    private init() {
        cache.countLimit = 8
    }

    func image(for base64: String?) -> UIImage? {
        guard let raw = base64, !raw.isEmpty else { return nil }
        let key = "\(raw.count):\(raw.prefix(24)):\(raw.suffix(24))" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        let payload: String
        if let comma = raw.firstIndex(of: ","), raw.hasPrefix("data:") {
            payload = String(raw[raw.index(after: comma)...])
        } else {
            payload = raw
        }
        guard let data = Data(base64Encoded: payload, options: .ignoreUnknownCharacters),
              let img = UIImage(data: data) else { return nil }
        cache.setObject(img, forKey: key)
        return img
    }
}
#endif

private struct RainAmbientLayer: View {
    let dark: Bool
    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 24.0)) { timeline in
            Canvas { ctx, size in
                let t = timeline.date.timeIntervalSinceReferenceDate
                for i in 0..<28 {
                    let seed = Double(i) * 1.6180339
                    let x = (seed.truncatingRemainder(dividingBy: 1.0)) * size.width
                    let speed = 180.0 + Double(i % 5) * 35.0
                    let y = (t * speed + Double(i) * 53.0).truncatingRemainder(dividingBy: size.height + 40.0) - 20.0
                    var p = Path()
                    p.move(to: CGPoint(x: x, y: y))
                    p.addLine(to: CGPoint(x: x - 3, y: y + 16))
                    ctx.stroke(p, with: .color((dark ? Color.cyan : Color.blue).opacity(0.32)), lineWidth: 1)
                }
            }
        }
        .allowsHitTesting(false)
    }
}

/// Unified Apple Liquid Glass surface modifier honoring:
/// - All 5 Built-in Visual Themes (`liquidClear`, `liquidAurora`, `obsidianOptical`, `glacierFrosted`, `classicMinimal`)
/// - 3-Tier Glass Density (`light`, `balanced`, `frosted`)
/// - Active `schemaVersion = 2` plugin `GoGlassPreset` overrides!
struct DshLiquidGlassSurfaceModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let spec: DswGlassMaterialSpec
    let theme: AppVisualTheme
    let intensity: GlassIntensityPreference
    let pluginOverride: GoGlassPreset?
    let accentTint: Color?
    let interactive: Bool
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    func body(content: Content) -> some View {
        let dark = colorScheme == .dark
        let resolved = spec.resolved(theme: theme, intensity: intensity, pluginOverride: pluginOverride)
        let rimOpacity = dark ? resolved.rimOpacityDark : resolved.rimOpacityLight
        let pluginRimColor: Color? = {
            let hex = dark ? pluginOverride?.rimDark : pluginOverride?.rimLight
            return hex.flatMap { DshRGB(hexString: $0) }.map { Color(dsh: $0) }
        }()
        let pluginTintColor: Color? = {
            let hex = dark ? pluginOverride?.tintDark : pluginOverride?.tintLight
            return hex.flatMap { DshRGB(hexString: $0) }.map { Color(dsh: $0) }
        }()
        let effectiveTint = accentTint ?? pluginTintColor

        if !theme.isLiquidGlass || reduceTransparency {
            content
                .background(
                    shape.fill(dark ? Color(hex: 0x151923) : Color.white)
                )
                .overlay(
                    shape.strokeBorder(
                        (dark ? Color.white : Color.black).opacity(dark ? 0.12 : 0.08),
                        lineWidth: 0.75
                    )
                )
        } else if #available(iOS 26.0, *) {
            content
                .glassEffect(resolvedNativeGlass(spec: resolved, tint: effectiveTint), in: shape)
                .overlay(
                    Group {
                        if theme == .liquidAurora || resolved.dispersion > 0.03 {
                            shape.strokeBorder(
                                AngularGradient(
                                    colors: [
                                        Color.white.opacity(rimOpacity * 0.9),
                                        Color.cyan.opacity(0.45),
                                        Color.purple.opacity(0.35),
                                        Color.white.opacity(rimOpacity * 0.6),
                                    ],
                                    center: .center
                                ),
                                lineWidth: 1.0
                            )
                            .allowsHitTesting(false)
                        } else if let pluginRimColor {
                            shape.strokeBorder(pluginRimColor.opacity(rimOpacity * 0.65), lineWidth: 0.9)
                                .allowsHitTesting(false)
                        } else if dark {
                            // Crisp 45-degree Fresnel top-left rim matching Android 21_apple_glass_hero_dark
                            shape.strokeBorder(
                                LinearGradient(
                                    colors: [
                                        Color.white.opacity(0.34),
                                        Color.white.opacity(0.08),
                                        Color(hex: 0x60A5FA).opacity(0.22),
                                    ],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: 0.85
                            )
                            .allowsHitTesting(false)
                        }
                    }
                )
        } else {
            let material: Material = intensity == .frosted || theme == .glacierFrosted
                ? .regularMaterial
                : (intensity == .light ? .ultraThinMaterial : .thinMaterial)
            content
                .background(shape.fill(material))
                .background(
                    Group {
                        if let effectiveTint {
                            shape.fill(effectiveTint.opacity(dark ? 0.20 : 0.14))
                        } else {
                            shape.fill((dark ? Color(hex: 0x0B1324) : Color.white).opacity(dark ? resolved.tintAlphaDark : resolved.tintAlphaLight * 0.58))
                        }
                    }
                )
                .overlay(
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [
                                (pluginRimColor ?? Color.white).opacity(rimOpacity),
                                Color.white.opacity(rimOpacity * 0.18),
                                (effectiveTint ?? Color(hex: 0x60A5FA)).opacity(rimOpacity * 0.44),
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 0.95
                    )
                )
                .shadow(color: Color.black.opacity(dark ? 0.40 : 0.07), radius: 14, x: 0, y: 6)
        }
    }

    @available(iOS 26.0, *)
    private func resolvedNativeGlass(spec: DswGlassMaterialSpec, tint: Color?) -> Glass {
        let isHeavyFrost = intensity == .frosted || theme == .glacierFrosted || spec.variant == .tinted
        var base: Glass = isHeavyFrost ? .regular : .clear
        if let tint {
            base = base.tint(tint.opacity(0.26))
        }
        return interactive ? base.interactive() : base
    }
}

/// High-readability frosted porcelain drawer surface (prevents underlying icons from bleeding stains behind drawer text).
struct DshDrawerGlassModifier: ViewModifier {
    let theme: AppVisualTheme
    let cornerRadius: CGFloat
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        let dark = colorScheme == .dark
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content
            .background(
                shape.fill(theme.isLiquidGlass ? AnyShapeStyle(.regularMaterial) : AnyShapeStyle(dark ? Color(hex: 0x121620) : Color.white))
            )
            .background(
                shape.fill(
                    dark
                        ? Color(hex: 0x0B101B).opacity(theme.isLiquidGlass ? 0.84 : 0.98)
                        : Color(hex: 0xFAFBFD).opacity(theme.isLiquidGlass ? 0.90 : 0.99)
                )
            )
            .overlay(
                shape.strokeBorder(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(dark ? 0.24 : 0.92),
                            Color.white.opacity(dark ? 0.06 : 0.32),
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 0.9
                )
            )
            .shadow(color: Color.black.opacity(dark ? 0.48 : 0.14), radius: 26, x: 0, y: 10)
    }
}

extension View {
    func dshGlass<S: InsettableShape>(
        in shape: S,
        spec: DswGlassMaterialSpec = DswGlassTokens.card,
        theme: AppVisualTheme,
        intensity: GlassIntensityPreference = .balanced,
        pluginOverride: GoGlassPreset? = nil,
        tint: Color? = nil,
        interactive: Bool = false
    ) -> some View {
        modifier(DshLiquidGlassSurfaceModifier(
            shape: shape,
            spec: spec,
            theme: theme,
            intensity: intensity,
            pluginOverride: pluginOverride,
            accentTint: tint,
            interactive: interactive
        ))
    }

    func dshGlassCard(
        cornerRadius: CGFloat = 22,
        spec: DswGlassMaterialSpec = DswGlassTokens.card,
        theme: AppVisualTheme,
        intensity: GlassIntensityPreference = .balanced,
        pluginOverride: GoGlassPreset? = nil,
        tint: Color? = nil,
        interactive: Bool = false
    ) -> some View {
        dshGlass(
            in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous),
            spec: spec,
            theme: theme,
            intensity: intensity,
            pluginOverride: pluginOverride,
            tint: tint,
            interactive: interactive
        )
    }

    func dshGlassCapsule(
        spec: DswGlassMaterialSpec = DswGlassTokens.pill,
        theme: AppVisualTheme,
        intensity: GlassIntensityPreference = .balanced,
        pluginOverride: GoGlassPreset? = nil,
        tint: Color? = nil,
        interactive: Bool = true
    ) -> some View {
        dshGlass(
            in: Capsule(),
            spec: spec,
            theme: theme,
            intensity: intensity,
            pluginOverride: pluginOverride,
            tint: tint,
            interactive: interactive
        )
    }

    func dshDrawerSurface(theme: AppVisualTheme, cornerRadius: CGFloat = 28) -> some View {
        modifier(DshDrawerGlassModifier(theme: theme, cornerRadius: cornerRadius))
    }
}

/// Fluid Liquid Glass cluster wrapper: uses iOS 26+ `GlassEffectContainer` for droplet morphing and falls back to `HStack`.
struct DshGlassCluster<Content: View>: View {
    let spacing: CGFloat
    @ViewBuilder let content: () -> Content

    init(spacing: CGFloat = 10, @ViewBuilder content: @escaping () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                HStack(spacing: spacing) {
                    content()
                }
            }
        } else {
            HStack(spacing: spacing) {
                content()
            }
        }
    }
}

/// Circular Liquid Glass chrome button (top bar hamburger, settings, inspector, scroll-to-bottom).
struct DshGlassCircleButton: View {
    let systemImage: String
    let theme: AppVisualTheme
    var tint: Color? = nil
    var foreground: Color = .primary
    var size: CGFloat = 42
    var useTwoLineMenu: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if useTwoLineMenu {
                    DshTwoLineMenuIcon()
                } else {
                    Image(systemName: systemImage)
                        .font(.system(size: 16, weight: .semibold))
                }
            }
            .foregroundStyle(foreground)
            .frame(width: size, height: size)
            .dshGlass(in: Circle(), spec: DswGlassTokens.chrome, theme: theme, tint: tint, interactive: true)
        }
        .buttonStyle(.plain)
    }
}

/// Crisp authentic vendor brand mark across all 13 supported providers with ZERO background box or avatar frame.
struct VendorIconView: View {
    let brand: ModelVendorBrand
    var size: CGFloat = 18

    var body: some View {
        Group {
            switch brand {
            case .deepseek:
                Image("BrandDeepSeek")
                    .resizable()
                    .scaledToFit()
            case .openai:
                Image("BrandOpenAI")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.primary)
            case .anthropic:
                Image("BrandAnthropic")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.primary)
            case .google:
                Image("BrandGemma")
                    .resizable()
                    .scaledToFit()
            case .qwen:
                Image("BrandQwen")
                    .resizable()
                    .scaledToFit()
            case .meta:
                Image("BrandMeta")
                    .resizable()
                    .scaledToFit()
            case .zhipu:
                Canvas { ctx, s in
                    var p = Path()
                    p.move(to: CGPoint(x: s.width * 0.16, y: s.height * 0.22))
                    p.addLine(to: CGPoint(x: s.width * 0.84, y: s.height * 0.22))
                    p.addLine(to: CGPoint(x: s.width * 0.18, y: s.height * 0.78))
                    p.addLine(to: CGPoint(x: s.width * 0.84, y: s.height * 0.78))
                    ctx.stroke(p, with: .color(Color(hex: 0x2563EB)), style: StrokeStyle(lineWidth: max(2.2, s.width * 0.15), lineCap: .round, lineJoin: .round))
                }
            case .kimi:
                Canvas { ctx, s in
                    var p = Path()
                    p.move(to: CGPoint(x: s.width * 0.26, y: s.height * 0.16))
                    p.addLine(to: CGPoint(x: s.width * 0.26, y: s.height * 0.84))
                    p.move(to: CGPoint(x: s.width * 0.76, y: s.height * 0.20))
                    p.addLine(to: CGPoint(x: s.width * 0.30, y: s.height * 0.52))
                    p.addLine(to: CGPoint(x: s.width * 0.78, y: s.height * 0.82))
                    ctx.stroke(p, with: .color(Color(hex: 0x0EA5E9)), style: StrokeStyle(lineWidth: max(2.0, s.width * 0.14), lineCap: .round, lineJoin: .round))
                    ctx.fill(Path(ellipseIn: CGRect(x: s.width * 0.68, y: s.height * 0.12, width: s.width * 0.18, height: s.width * 0.18)), with: .color(Color(hex: 0x38BDF8)))
                }
            case .minimax:
                Canvas { ctx, s in
                    var p = Path()
                    p.move(to: CGPoint(x: s.width * 0.14, y: s.height * 0.76))
                    p.addLine(to: CGPoint(x: s.width * 0.30, y: s.height * 0.24))
                    p.addLine(to: CGPoint(x: s.width * 0.50, y: s.height * 0.60))
                    p.addLine(to: CGPoint(x: s.width * 0.70, y: s.height * 0.24))
                    p.addLine(to: CGPoint(x: s.width * 0.86, y: s.height * 0.76))
                    ctx.stroke(p, with: .linearGradient(Gradient(colors: [Color(hex: 0xF97316), Color(hex: 0xEC4899)]), startPoint: .zero, endPoint: CGPoint(x: s.width, y: s.height)), style: StrokeStyle(lineWidth: max(2.0, s.width * 0.14), lineCap: .round, lineJoin: .round))
                }
            case .microsoft:
                Canvas { ctx, s in
                    let g = s.width * 0.08
                    let w = (s.width - g * 3) / 2
                    ctx.fill(Path(CGRect(x: g, y: g, width: w, height: w)), with: .color(Color(hex: 0xF25022)))
                    ctx.fill(Path(CGRect(x: g * 2 + w, y: g, width: w, height: w)), with: .color(Color(hex: 0x7FBA00)))
                    ctx.fill(Path(CGRect(x: g, y: g * 2 + w, width: w, height: w)), with: .color(Color(hex: 0x00A4EF)))
                    ctx.fill(Path(CGRect(x: g * 2 + w, y: g * 2 + w, width: w, height: w)), with: .color(Color(hex: 0xFFB900)))
                }
            case .huggingface:
                Image(systemName: "face.smiling.inverse")
                    .foregroundStyle(Color(hex: 0xF59E0B))
            case .mistral:
                Canvas { ctx, s in
                    let colors = [Color(hex: 0xFACC15), Color(hex: 0xF97316), Color(hex: 0xEA580C)]
                    for row in 0..<3 {
                        let y = s.height * (0.20 + Double(row) * 0.24)
                        let h = s.height * 0.17
                        ctx.fill(Path(CGRect(x: s.width * 0.14, y: y, width: s.width * 0.72, height: h)), with: .color(colors[row]))
                    }
                }
            case .xai:
                Canvas { ctx, s in
                    var p = Path()
                    p.move(to: CGPoint(x: s.width * 0.20, y: s.height * 0.20))
                    p.addLine(to: CGPoint(x: s.width * 0.80, y: s.height * 0.80))
                    p.move(to: CGPoint(x: s.width * 0.80, y: s.height * 0.20))
                    p.addLine(to: CGPoint(x: s.width * 0.20, y: s.height * 0.80))
                    ctx.stroke(p, with: .foreground, style: StrokeStyle(lineWidth: max(2.2, s.width * 0.15), lineCap: .round))
                }
            case .generic:
                Image(systemName: "cpu")
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: size, height: size)
    }
}
