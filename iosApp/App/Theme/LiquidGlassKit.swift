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

/// Minimalist two-line menu icon matching reference top-left `=` button.
struct DshTwoLineMenuIcon: View {
    var body: some View {
        Image(systemName: "equal")
            .font(.system(size: 16, weight: .semibold))
    }
}

/// Dashed-circle pen icon for Incognito / Temporary Chat (matching reference Fig. 1 top-right).
struct DshTemporaryChatIcon: View {
    var isActive: Bool = false
    var accent: Color = .blue

    var body: some View {
        ZStack {
            Circle()
                .strokeBorder(
                    isActive ? accent : Color.primary.opacity(0.68),
                    style: StrokeStyle(lineWidth: 1.4, lineCap: .round, dash: [2.2, 3.0])
                )
                .frame(width: 20, height: 20)
            Image(systemName: "pencil")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(isActive ? accent : .primary)
                .offset(x: 1, y: -1)
        }
    }
}

/// Live real-time conversation icon (sleek side-profile speaking silhouette + 2 sound wave arcs,
/// matching reference Fig. 1 / Fig. 4 bottom-right button).
struct DshLiveVoiceIcon: View {
    var body: some View {
        DshLiveVoiceShape()
            .stroke(style: StrokeStyle(lineWidth: 1.38, lineCap: .round, lineJoin: .round))
            .frame(width: 22, height: 22)
    }
}

private struct DshLiveVoiceShape: Shape {
    func path(in rect: CGRect) -> Path {
        let w = rect.width
        let h = rect.height
        var path = Path()

        // Smooth minimalist speaking profile facing right (forehead -> nose -> lips -> chin -> neck)
        path.move(to: CGPoint(x: w * 0.20, y: h * 0.15))
        // Forehead to brow
        path.addCurve(
            to: CGPoint(x: w * 0.36, y: h * 0.34),
            control1: CGPoint(x: w * 0.32, y: h * 0.17),
            control2: CGPoint(x: w * 0.36, y: h * 0.25)
        )
        // Nose bridge out to soft nose tip
        path.addCurve(
            to: CGPoint(x: w * 0.44, y: h * 0.47),
            control1: CGPoint(x: w * 0.37, y: h * 0.39),
            control2: CGPoint(x: w * 0.45, y: h * 0.43)
        )
        // Under nose to upper lip
        path.addQuadCurve(
            to: CGPoint(x: w * 0.38, y: h * 0.52),
            control: CGPoint(x: w * 0.43, y: h * 0.50)
        )
        // Speaking lip to soft chin
        path.addCurve(
            to: CGPoint(x: w * 0.39, y: h * 0.67),
            control1: CGPoint(x: w * 0.43, y: h * 0.56),
            control2: CGPoint(x: w * 0.42, y: h * 0.63)
        )
        // Smooth jawline curving into throat
        path.addCurve(
            to: CGPoint(x: w * 0.16, y: h * 0.85),
            control1: CGPoint(x: w * 0.36, y: h * 0.74),
            control2: CGPoint(x: w * 0.24, y: h * 0.78)
        )

        // Inner sound wave arc cleanly separated from the mouth (explicit move avoids CGPath arc chords)
        path.move(to: CGPoint(x: w * 0.60, y: h * 0.43))
        path.addQuadCurve(
            to: CGPoint(x: w * 0.60, y: h * 0.69),
            control: CGPoint(x: w * 0.70, y: h * 0.56)
        )

        // Outer sound wave arc
        path.move(to: CGPoint(x: w * 0.74, y: h * 0.34))
        path.addQuadCurve(
            to: CGPoint(x: w * 0.74, y: h * 0.78),
            control: CGPoint(x: w * 0.88, y: h * 0.56)
        )

        return path
    }
}

/// Ambient backdrop mood synced to Chat (deep cobalt), Task (indigo-violet), and Live Voice (electric sapphire).
enum DshBackdropMood: Equatable {
    case chat
    case task
    case live
}

/// Adaptive Apple Liquid Glass backdrop canvas:
/// - Dark: pure tranquil OLED obsidian top canvas with a rich bottom-anchored aurora glow
///   (cobalt blue in Chat mode, indigo-violet in Task mode, electric sapphire in Live mode).
/// - Light: crisp pure white upper canvas with a soft sky-blue horizon halo in Chat mode,
///   a richer diagonal cornflower-indigo dual cloud in Task mode, and an entry lime-emerald-cyan
///   Halftone Dot-Matrix energy wave that dissolves smoothly into the Task aurora.
/// - Plugin Runtime: renders active `GoBackground` image/color/motion overlay when enabled.
struct DshAuroraBackdrop: View {
    let theme: AppVisualTheme
    let accent: DshAccent
    var pluginBackground: GoPlugin? = nil
    @State private var loadedWallpaper: UIImage?
    var mood: DshBackdropMood = .chat
    var showBottomAura: Bool = true
    var taskWaveTrigger: Int = 0
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var activeWaveStart: Date? = nil

    var body: some View {
        let dark = colorScheme == .dark
        ZStack {
            if theme.isLiquidGlass {
                // Render the static base canvas + vertical wash + 3 Gaussian radial clouds directly as
                // native SwiftUI GPU gradients without `.drawingGroup(opaque: true)`. On iOS 26+ floating
                // partial-height sheets, `.drawingGroup(opaque: true)` sizes its offscreen Metal layer
                // (`CGDrawingView`) to the safe-area-inset rect anchored at top-left, leaving translucent
                // strips along the trailing and bottom edges. These gradients use zero blur passes and
                // zero idle timers while preserving smooth mood/aura animations.
                ZStack {
                    switch theme {
                    case .obsidianOptical:
                        (dark ? Color(hex: 0x000000) : Color(hex: 0xF7F8FB))
                    case .glacierFrosted:
                        LinearGradient(
                            colors: dark ? [Color(hex: 0x030712), Color(hex: 0x0B1528)] : [Color(hex: 0xF8FBFF), Color(hex: 0xEAF2FC)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    case .liquidAurora:
                        LinearGradient(
                            colors: dark ? [Color(hex: 0x000000), Color(hex: 0x060B1A)] : [Color(hex: 0xFFFFFF), Color(hex: 0xF1F5FF)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    default:
                        // liquidClear default: pure OLED black in dark mode, clean white in light mode
                        (dark ? Color(hex: 0x000000) : Color(hex: 0xFFFFFF))
                    }

                    // Bottom-anchored ambient aurora rendered via single-pass RadialGradients (ZERO offscreen Gaussian blur
                    // passes and ZERO idle repeatForever GPU ticks so ProMotion OLED can drop to 1–10 Hz when idle!).
                    if showBottomAura || dark {
                        GeometryReader { geo in
                            let w = geo.size.width
                            let h = geo.size.height

                            let primaryOrbColor: Color = {
                                switch mood {
                                case .chat:
                                    return dark ? Color(hex: 0x1D4ED8) : Color(hex: 0x93C5FD)
                                case .task:
                                    return dark ? Color(hex: 0x4338CA) : Color(hex: 0x6366F1)
                                case .live:
                                    return dark ? Color(hex: 0x2563EB) : Color(hex: 0x0284C7)
                                }
                            }()
                            let secondaryOrbColor: Color = {
                                switch mood {
                                case .chat:
                                    return dark ? Color(hex: 0x1E3A8A) : Color(hex: 0xBAE6FD)
                                case .task:
                                    return dark ? Color(hex: 0x6D28D9) : Color(hex: 0x60A5FA)
                                case .live:
                                    return dark ? Color(hex: 0x0EA5E9) : Color(hex: 0x38BDF8)
                                }
                            }()
                            let accentOrbColor: Color = {
                                switch mood {
                                case .chat:
                                    return dark ? Color(hex: 0x0284C7) : Color(hex: 0xDBEAFE)
                                case .task:
                                    return dark ? Color(hex: 0x4F46E5) : Color(hex: 0xA5B4FC)
                                case .live:
                                    return dark ? Color(hex: 0x38BDF8) : Color(hex: 0x7DD3FC)
                                }
                            }()

                            let primaryAlpha: Double = dark
                                ? (showBottomAura ? (mood == .live ? 0.44 : (mood == .task ? 0.40 : 0.32)) : 0.12)
                                : (mood == .task ? 0.32 : 0.24)
                            let secondaryAlpha: Double = dark
                                ? (showBottomAura ? (mood == .task ? 0.30 : 0.22) : 0.07)
                                : (mood == .task ? 0.28 : 0.19)
                            let accentAlpha: Double = dark
                                ? (showBottomAura ? 0.18 : 0.05)
                                : (mood == .task ? 0.22 : 0.14)

                            // Seamless atmospheric vertical base wash (zero edges)
                            LinearGradient(
                                stops: [
                                    .init(color: Color.clear, location: 0.0),
                                    .init(color: Color.clear, location: 0.34),
                                    .init(color: accentOrbColor.opacity(accentAlpha * 0.22), location: 0.62),
                                    .init(color: secondaryOrbColor.opacity(secondaryAlpha * 0.48), location: 0.84),
                                    .init(color: primaryOrbColor.opacity(primaryAlpha * 0.62), location: 1.0),
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )

                            // 3 Gaussian-falloff circular clouds stretched via scaleEffect so alpha reaches EXACT 0.0
                            // BEFORE touching the circle boundary — mathematically ZERO hard clipped arcs, 0% idle CPU!
                            let primaryD = max(w * 1.48, h * 0.72)
                            Self.gaussianAuroraCloud(color: primaryOrbColor, alpha: primaryAlpha, diameter: primaryD)
                                .scaleEffect(x: mood == .task ? 1.32 : 1.24, y: mood == .task ? 0.84 : 0.76)
                                .position(
                                    x: w * (mood == .task ? 0.66 : 0.50),
                                    y: h * (mood == .task ? 0.88 : 0.94)
                                )

                            let secD = max(w * 1.34, h * 0.64)
                            Self.gaussianAuroraCloud(color: secondaryOrbColor, alpha: secondaryAlpha, diameter: secD)
                                .scaleEffect(x: mood == .task ? 1.28 : 1.18, y: mood == .task ? 0.80 : 0.72)
                                .position(
                                    x: w * (mood == .task ? 0.24 : 0.72),
                                    y: h * (mood == .task ? 0.92 : 0.86)
                                )

                            let accD = max(w * 1.18, h * 0.56)
                            Self.gaussianAuroraCloud(color: accentOrbColor, alpha: accentAlpha, diameter: accD)
                                .scaleEffect(x: 1.12, y: 0.92)
                                .position(
                                    x: w * (mood == .task ? 0.84 : 0.22),
                                    y: h * (mood == .task ? 0.70 : 0.88)
                                )
                        }
                        .animation(.easeInOut(duration: 0.55), value: mood)
                        .animation(.easeInOut(duration: 0.32), value: showBottomAura)
                    }
                }
                .clipped()

                // Task Mode Entry Signature: Lime-Emerald-Cyan Halftone Dot-Matrix Wave dissolving into Indigo Aurora
                if showBottomAura && mood == .task && !reduceMotion, let waveStart = activeWaveStart {
                    DshTaskDotMatrixWaveOverlay(startDate: waveStart, isDark: dark)
                        .allowsHitTesting(false)
                }
            } else {
                (dark ? Color(hex: 0x0A0C10) : Color(hex: 0xF7F8FA))
            }

            // Active Plugin Background Layer (GoBackground)
            if let bg = pluginBackground?.background {
                pluginBackgroundOverlay(bg, dark: dark)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .ignoresSafeArea()
        .onChange(of: taskWaveTrigger) { _, _ in
            triggerTaskWave()
        }
        .onChange(of: mood) { oldMood, newMood in
            if newMood == .task && oldMood != .task {
                triggerTaskWave()
            } else if newMood != .task {
                activeWaveStart = nil
            }
        }
    }

    /// Produces a 7-stop Gaussian bell-curve radial cloud whose alpha reaches exact `0.0` at 98% radius,
    /// eliminating any hard elliptical clip edges when stretched via `.scaleEffect` while requiring zero blur passes.
    private static func gaussianAuroraCloud(color: Color, alpha: Double, diameter: CGFloat) -> some View {
        Circle()
            .fill(
                RadialGradient(
                    stops: [
                        .init(color: color.opacity(alpha), location: 0.00),
                        .init(color: color.opacity(alpha * 0.80), location: 0.18),
                        .init(color: color.opacity(alpha * 0.50), location: 0.36),
                        .init(color: color.opacity(alpha * 0.24), location: 0.55),
                        .init(color: color.opacity(alpha * 0.08), location: 0.74),
                        .init(color: color.opacity(alpha * 0.015), location: 0.90),
                        .init(color: color.opacity(0.0), location: 0.98),
                    ],
                    center: .center,
                    startRadius: 0,
                    endRadius: diameter * 0.49
                )
            )
            .frame(width: diameter, height: diameter)
    }

    private func triggerTaskWave() {
        guard !reduceMotion, showBottomAura, mood == .task else { return }
        let now = Date()
        activeWaveStart = now
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(1950))
            if activeWaveStart == now {
                activeWaveStart = nil
            }
        }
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
            let pluginKey = pluginBackground.map { "wallpaper|\($0.id)|v\($0.effectiveVersion)|\(dark)" }
            Color.clear.task(id: pluginKey) {
                loadedWallpaper = nil
                guard let b64 = (dark ? bg.imageBase64Dark : bg.imageBase64) ?? bg.imageBase64 ?? bg.imageBase64Dark else { return }
                let image = await MediaAssetCache.shared.loadBase64ImageAsync(assetKey: pluginKey, base64: b64, maxPixelEdge: 1440)
                if !Task.isCancelled { loadedWallpaper = image }
            }
            if let uiImg = loadedWallpaper {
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

/// Shared optical blur-dissolve transition matching Gemini's silky mode-switch headline & chrome morph.
private struct DshBlurDissolveModifier: ViewModifier {
    let blurRadius: CGFloat
    let opacity: Double
    let scale: CGFloat

    func body(content: Content) -> some View {
        content
            .blur(radius: blurRadius)
            .opacity(opacity)
            .scaleEffect(scale)
    }
}

extension AnyTransition {
    static var dshBlurDissolve: AnyTransition {
        .modifier(
            active: DshBlurDissolveModifier(blurRadius: 8, opacity: 0, scale: 0.965),
            identity: DshBlurDissolveModifier(blurRadius: 0, opacity: 1, scale: 1.0)
        )
    }

    static var dshSubtleBlurDissolve: AnyTransition {
        .modifier(
            active: DshBlurDissolveModifier(blurRadius: 5, opacity: 0, scale: 0.92),
            identity: DshBlurDissolveModifier(blurRadius: 0, opacity: 1, scale: 1.0)
        )
    }
}

/// Gemini-style Task-mode entry signature:
/// Blooms a lime-emerald-cyan radiant wash overlaid with a pulsing radial Halftone Dot-Matrix grid
/// from the bottom horizon, then smoothly shifts hue to turquoise-indigo and dissolves cleanly into
/// the steady-state Task aurora (self-terminates after ~1.85s for zero steady-state CPU usage).
private struct DshTaskDotMatrixWaveOverlay: View {
    let startDate: Date
    let isDark: Bool

    private static let totalDuration: Double = 1.85

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 60.0)) { context in
            let elapsed = max(0, context.date.timeIntervalSince(startDate))
            let t = min(1.0, elapsed / Self.totalDuration)
            Canvas { ctx, size in
                guard t < 0.999 else { return }

                let w = size.width
                let h = size.height
                let origin = CGPoint(x: w * 0.5, y: h * 0.90)

                // Smooth rise (0 -> 0.22) and gentle dissolve (0.62 -> 1.0)
                let fadeIn = smoothstep(0.0, 0.20, t)
                let washFadeOut = 1.0 - smoothstep(0.62, 1.0, t)
                let dotsFadeOut = 1.0 - smoothstep(0.46, 0.88, t)
                let washLife = fadeIn * washFadeOut
                let dotsLife = fadeIn * dotsFadeOut

                // Color shift: Lime-Green (0..0.42) -> Emerald-Cyan (0.42..0.72) -> Cornflower-Indigo (0.72..1.0)
                let hueMix = smoothstep(0.32, 0.80, t)
                let innerColor = blendRGB(
                    from: isDark ? (0.29, 0.87, 0.50) : (0.76, 0.96, 0.44),
                    to: isDark ? (0.22, 0.74, 0.97) : (0.38, 0.68, 0.98),
                    t: hueMix
                )
                let midColor = blendRGB(
                    from: isDark ? (0.06, 0.72, 0.51) : (0.34, 0.88, 0.56),
                    to: isDark ? (0.39, 0.40, 0.95) : (0.50, 0.55, 0.97),
                    t: hueMix
                )

                // 1. Soft lime -> emerald -> cyan -> indigo radial bloom from bottom horizon
                if washLife > 0.005 {
                    let bloomRadius = max(w, h * 0.66) * (0.72 + 0.34 * smoothstep(0.0, 0.75, t))
                    let grad = Gradient(stops: [
                        .init(color: innerColor.opacity((isDark ? 0.44 : 0.54) * washLife), location: 0.0),
                        .init(color: midColor.opacity((isDark ? 0.30 : 0.38) * washLife), location: 0.46),
                        .init(color: midColor.opacity(0.0), location: 1.0),
                    ])
                    ctx.fill(
                        Path(CGRect(origin: .zero, size: size)),
                        with: .radialGradient(grad, center: origin, startRadius: 8, endRadius: bloomRadius)
                    )
                }

                // 2. Pulsing Halftone Dot-Matrix Lattice sweeping upward across the lower half
                if dotsLife > 0.005 {
                    let spacing: CGFloat = 14.0
                    let topBound = h * 0.40
                    let startY = floor(topBound / spacing) * spacing
                    let cols = Int(ceil(w / spacing)) + 1
                    let offsetX = (w - CGFloat(cols - 1) * spacing) * 0.5
                    let maxReach = max(w * 0.78, h * 0.52)
                    let waveFront = maxReach * (0.24 + 0.92 * smoothstep(0.0, 0.82, t))
                    let dotTint: Color = isDark
                        ? blendRGB(from: (0.65, 0.98, 0.78), to: (0.65, 0.85, 1.0), t: hueMix)
                        : Color.white

                    var y = startY
                    while y <= h + spacing {
                        let dy = origin.y - y
                        let vertFactor = clamp01(1.0 - max(0, (h * 0.82 - y)) / (h * 0.40))
                        if vertFactor > 0.01 {
                            for c in 0..<cols {
                                let x = offsetX + CGFloat(c) * spacing
                                let dx = x - origin.x
                                let dist = hypot(dx, dy * 1.08)
                                let radialEnv = clamp01(1.0 - dist / maxReach)
                                guard radialEnv > 0.02 else { continue }

                                // Soft expanding ring wave + inner glow fill
                                let bandDist = abs(dist - waveFront)
                                let ringBoost = exp(-pow(Double(bandDist) / Double(maxReach * 0.24), 2.0))
                                let coreFill = smoothstep(Double(waveFront) + Double(maxReach * 0.14), Double(waveFront) - Double(maxReach * 0.18), Double(dist))
                                let strength = Double(radialEnv) * Double(vertFactor) * (0.42 * coreFill + 0.78 * ringBoost) * dotsLife
                                guard strength > 0.03 else { continue }

                                let radius = CGFloat(0.65 + min(1.0, strength) * 2.55)
                                let rect = CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)
                                let alpha = min(isDark ? 0.62 : 0.76, strength * (isDark ? 0.78 : 0.92))
                                ctx.fill(Path(ellipseIn: rect), with: .color(dotTint.opacity(alpha)))
                            }
                        }
                        y += spacing
                    }
                }
            }
        }
        .ignoresSafeArea()
    }

    private func smoothstep(_ edge0: Double, _ edge1: Double, _ x: Double) -> Double {
        guard edge1 != edge0 else { return x >= edge1 ? 1 : 0 }
        let u = min(1.0, max(0.0, (x - edge0) / (edge1 - edge0)))
        return u * u * (3.0 - 2.0 * u)
    }

    private func clamp01(_ v: CGFloat) -> CGFloat {
        min(1.0, max(0.0, v))
    }

    private func blendRGB(from a: (Double, Double, Double), to b: (Double, Double, Double), t: Double) -> Color {
        Color(
            red: a.0 + (b.0 - a.0) * t,
            green: a.1 + (b.1 - a.1) * t,
            blue: a.2 + (b.2 - a.2) * t
        )
    }
}

private struct RainAmbientLayer: View {
    let dark: Bool
    @Environment(\.dshPauseSpriteAnimations) private var pauseAnimations
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: pauseAnimations || reduceMotion)) { timeline in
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
        let pluginRimColor: Color? = {
            let hex = dark ? pluginOverride?.rimDark : pluginOverride?.rimLight
            return hex.flatMap { DshRGB(hexString: $0) }.map { Color(dsh: $0) }
        }()
        let pluginTintColor: Color? = {
            let hex = dark ? pluginOverride?.tintDark : pluginOverride?.tintLight
            return hex.flatMap { DshRGB(hexString: $0) }.map { Color(dsh: $0) }
        }()
        let effectiveTint = accentTint ?? pluginTintColor
        let isScrollingContentCard = (spec == DswGlassTokens.card)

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
        } else if isScrollingContentCard {
            // Apple iOS 26/27 Liquid Glass HIG & 120 Hz ProMotion optimization:
            // Reserve live `.glassEffect()` backdrop refraction for floating navigation chrome (`chrome`/`floating`/`pill`),
            // and render repeating ScrollView content cards (`DswGlassTokens.card`) in a single GPU pass with zero offscreen passes!
            let cardFill: Color = {
                if let effectiveTint {
                    return effectiveTint.opacity(dark ? 0.18 : 0.11)
                }
                let baseAlpha: Double = {
                    switch intensity {
                    case .light: return dark ? 0.06 : 0.72
                    case .balanced: return dark ? 0.085 : 0.84
                    case .frosted: return dark ? 0.12 : 0.92
                    }
                }()
                return dark ? Color(hex: 0x1C2436).opacity(min(0.92, baseAlpha * 6.5)) : Color.white.opacity(baseAlpha)
            }()
            content
                .background(shape.fill(cardFill))
                .overlay(
                    // Solid hairline border avoids CoreGraphics `CG::DisplayListExecutor::drawGradient`
                    // CPU rasterization on every scrolling card entering the 120Hz viewport.
                    shape.strokeBorder(
                        (pluginRimColor ?? (dark ? Color.white : Color.black)).opacity(dark ? 0.16 : 0.06),
                        lineWidth: 0.75
                    )
                    .allowsHitTesting(false)
                )
        } else if #available(iOS 26.0, *) {
            let resolved = spec.resolved(theme: theme, intensity: intensity, pluginOverride: pluginOverride)
            let rimOpacity = dark ? resolved.rimOpacityDark : resolved.rimOpacityLight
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
            let resolved = spec.resolved(theme: theme, intensity: intensity, pluginOverride: pluginOverride)
            let rimOpacity = dark ? resolved.rimOpacityDark : resolved.rimOpacityLight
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
    var interactive: Bool = true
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
            .dshGlass(in: Circle(), spec: DswGlassTokens.chrome, theme: theme, tint: tint, interactive: interactive)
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
            case .claude:
                Image("BrandClaude")
                    .resizable()
                    .scaledToFit()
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

// MARK: - App-Wide Tap-Outside Keyboard Dismissal (Works Across ScrollViews, Empty Canvas & Sheets)

@MainActor
enum DshKeyboardDismiss {
    private static var suppressedUntil: Date = .distantPast

    static var isSuppressed: Bool {
        Date() < suppressedUntil
    }

    /// Briefly suppresses the window-level tap-to-dismiss recognizer when a button intentionally
    /// transfers focus into a text field (e.g. Edit message, `@` mention, or prompt chip).
    static func suppressBriefly(seconds: TimeInterval = 0.25) {
        suppressedUntil = Date().addingTimeInterval(seconds)
    }

    /// Reliably resigns the active UIKit first responder across all windows (handles both single-line
    /// `UITextField` and SwiftUI multi-line `TextField(..., axis: .vertical)` / `UITextView`).
    static func dismiss() {
        #if canImport(UIKit)
        UIApplication.shared.sendAction(
            #selector(UIResponder.resignFirstResponder),
            to: nil,
            from: nil,
            for: nil
        )
        #endif
    }
}

#if canImport(UIKit)
private extension UIResponder {
    @MainActor private weak static var _dshCurrentFirstResponder: UIResponder?

    @MainActor
    static var dshCurrentFirstResponder: UIResponder? {
        _dshCurrentFirstResponder = nil
        UIApplication.shared.sendAction(#selector(dshCaptureFirstResponder), to: nil, from: nil, for: nil)
        return _dshCurrentFirstResponder
    }

    @objc private func dshCaptureFirstResponder() {
        MainActor.assumeIsolated {
            UIResponder._dshCurrentFirstResponder = self
        }
    }
}

/// Zero-size invisible bridge that installs one non-blocking `UITapGestureRecognizer` on the hosting
/// `UIWindow`, so tapping anywhere outside an active text input reliably dismisses the keyboard across
/// the main chat canvas, messages `ScrollView`, drawer, full-screen covers, and sheets.
struct DshKeyboardDismissWindowInstaller: UIViewRepresentable {
    func makeUIView(context: Context) -> DshKeyboardDismissProbeView {
        let view = DshKeyboardDismissProbeView()
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ uiView: DshKeyboardDismissProbeView, context: Context) {
        uiView.installOnWindowIfNeeded()
    }
}

final class DshKeyboardDismissProbeView: UIView {
    override func didMoveToWindow() {
        super.didMoveToWindow()
        installOnWindowIfNeeded()
    }

    func installOnWindowIfNeeded() {
        guard let window else { return }
        DshWindowKeyboardDismissHandler.shared.attach(to: window)
    }
}

@MainActor
private final class DshWindowKeyboardDismissHandler: NSObject, UIGestureRecognizerDelegate {
    static let shared = DshWindowKeyboardDismissHandler()
    private static let recognizerName = "DSHWindowKeyboardDismissTap"

    func attach(to window: UIWindow) {
        if window.gestureRecognizers?.contains(where: { $0.name == Self.recognizerName }) == true {
            return
        }
        let tap = UITapGestureRecognizer(target: self, action: #selector(handleWindowTap))
        tap.name = Self.recognizerName
        tap.cancelsTouchesInView = false
        tap.delaysTouchesBegan = false
        tap.delaysTouchesEnded = false
        tap.delegate = self
        window.addGestureRecognizer(tap)
    }

    @objc private func handleWindowTap() {
        guard !DshKeyboardDismiss.isSuppressed else { return }
        // Defer one runloop tick so any SwiftUI Button action on this tap runs first
        // (allowing buttons like Edit / `@` tools to call `DshKeyboardDismiss.suppressBriefly()`).
        DispatchQueue.main.async {
            guard !DshKeyboardDismiss.isSuppressed else { return }
            DshKeyboardDismiss.dismiss()
        }
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        true
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let window = gestureRecognizer.view as? UIWindow,
              let responder = UIResponder.dshCurrentFirstResponder,
              isTextInputResponder(responder) else {
            return false
        }
        // Keep keyboard open when tapping inside (or right on the rim of) the active text input itself
        if let responderView = responder as? UIView, responderView.window === window {
            let pointInWindow = touch.location(in: window)
            let frameInWindow = responderView.convert(responderView.bounds, to: window).insetBy(dx: -10, dy: -8)
            if frameInWindow.contains(pointInWindow) {
                return false
            }
        }
        // Keep keyboard open when tapping another text field, native UIControl, or text selection/edit UI
        if shouldIgnoreTouchView(touch.view) {
            return false
        }
        return true
    }

    private func isTextInputResponder(_ responder: UIResponder) -> Bool {
        if responder is UITextField || responder is UISearchBar { return true }
        if let tv = responder as? UITextView { return tv.isEditable }
        return responder is UITextInput
    }

    private func shouldIgnoreTouchView(_ view: UIView?) -> Bool {
        var current = view
        while let v = current {
            if v is UITextField || v is UISearchBar {
                return true
            }
            if let tv = v as? UITextView {
                if tv.isEditable { return true }
            } else if v is UITextInput {
                return true
            }
            let typeName = String(describing: type(of: v))
            if typeName.contains("TextSelection")
                || typeName.contains("EditMenu")
                || typeName.contains("CalloutBar")
                || typeName.contains("TextLoupe")
                || typeName.contains("Keyboard")
                || typeName.contains("InputSet") {
                return true
            }
            current = v.superview
        }
        return false
    }
}
#endif
