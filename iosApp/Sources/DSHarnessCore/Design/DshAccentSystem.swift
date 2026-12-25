import Foundation

/// Portable sRGB color triplet [0, 1] used across platform-independent core and SwiftUI.
public struct DshRGB: Codable, Sendable, Equatable, Hashable {
    public let r: Double
    public let g: Double
    public let b: Double
    public let a: Double

    public init(r: Double, g: Double, b: Double, a: Double = 1.0) {
        self.r = min(max(r, 0.0), 1.0)
        self.g = min(max(g, 0.0), 1.0)
        self.b = min(max(b, 0.0), 1.0)
        self.a = min(max(a, 0.0), 1.0)
    }

    public init(hex: UInt32, alpha: Double = 1.0) {
        self.init(
            r: Double((hex >> 16) & 0xFF) / 255.0,
            g: Double((hex >> 8) & 0xFF) / 255.0,
            b: Double(hex & 0xFF) / 255.0,
            a: alpha
        )
    }

    public init?(hexString: String) {
        let cleaned = hexString.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "#", with: "")
        guard cleaned.count == 6, let value = UInt32(cleaned, radix: 16) else {
            return nil
        }
        self.init(hex: value)
    }

    public var hexString: String {
        let ri = Int((r * 255.0).rounded())
        let gi = Int((g * 255.0).rounded())
        let bi = Int((b * 255.0).rounded())
        return String(format: "#%02X%02X%02X", ri, gi, bi)
    }

    public var relativeLuminance: Double {
        let rl = DshOklch.toLinear(r)
        let gl = DshOklch.toLinear(g)
        let bl = DshOklch.toLinear(b)
        return 0.2126 * rl + 0.7152 * gl + 0.0722 * bl
    }
}

/// OKLab / OKLCH perceptual color space matching Android DshAccentSystem.kt & ccch1mneyyy/dsh-go.
public struct DshOklch: Sendable, Equatable {
    public let l: Double
    public let c: Double
    public let h: Double

    public init(l: Double, c: Double, h: Double) {
        self.l = l
        self.c = c
        self.h = h
    }

    public func toRGB(alpha: Double = 1.0) -> DshRGB {
        let cl = min(max(l, 0.0), 1.0)
        var cc = max(0.0, c)
        var rgb = Self.toLinearRGB(l: cl, c: cc, h: h)
        if !Self.inGamut(rgb) {
            var lo = 0.0
            var hi = cc
            for _ in 0..<24 {
                let mid = (lo + hi) / 2.0
                if Self.inGamut(Self.toLinearRGB(l: cl, c: mid, h: h)) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            cc = lo
            rgb = Self.toLinearRGB(l: cl, c: cc, h: h)
        }
        return DshRGB(
            r: Self.toGamma(min(max(rgb.0, 0.0), 1.0)),
            g: Self.toGamma(min(max(rgb.1, 0.0), 1.0)),
            b: Self.toGamma(min(max(rgb.2, 0.0), 1.0)),
            a: alpha
        )
    }

    public static func fromRGB(_ color: DshRGB) -> DshOklch {
        let r = toLinear(color.r)
        let g = toLinear(color.g)
        let b = toLinear(color.b)
        let lp = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        let mp = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        let sp = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        let l = 0.2104542553 * lp + 0.7936177850 * mp - 0.0040720468 * sp
        let a = 1.9779984951 * lp - 2.4285922050 * mp + 0.4505937099 * sp
        let bb = 0.0259040371 * lp + 0.7827717662 * mp - 0.8086757660 * sp
        let c = sqrt(a * a + bb * bb)
        let rawH = (atan2(bb, a) * 180.0 / Double.pi).truncatingRemainder(dividingBy: 360.0)
        let h = rawH < 0 ? rawH + 360.0 : rawH
        return DshOklch(l: l, c: c, h: h)
    }

    public static func retint(_ color: DshRGB, hueShift: Double, chromaScale: Double) -> DshRGB {
        guard hueShift != 0.0 || chromaScale != 1.0 else { return color }
        let o = fromRGB(color)
        let raw = (o.h + hueShift).truncatingRemainder(dividingBy: 360.0)
        let nextH = raw < 0 ? raw + 360.0 : raw
        return DshOklch(l: o.l, c: o.c * chromaScale, h: nextH).toRGB(alpha: color.a)
    }

    private static func toLinearRGB(l: Double, c: Double, h: Double) -> (Double, Double, Double) {
        let rad = h * Double.pi / 180.0
        let a = c * cos(rad)
        let b = c * sin(rad)
        let lp = l + 0.3963377774 * a + 0.2158037573 * b
        let mp = l - 0.1055613458 * a - 0.0638541728 * b
        let sp = l - 0.0894841775 * a - 1.2914855480 * b
        let l3 = lp * lp * lp
        let m3 = mp * mp * mp
        let s3 = sp * sp * sp
        return (
            4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
            -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
            -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3
        )
    }

    private static func inGamut(_ rgb: (Double, Double, Double)) -> Bool {
        let eps = 1e-4
        return rgb.0 >= -eps && rgb.0 <= 1.0 + eps &&
               rgb.1 >= -eps && rgb.1 <= 1.0 + eps &&
               rgb.2 >= -eps && rgb.2 <= 1.0 + eps
    }

    static func toLinear(_ v: Double) -> Double {
        v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
    }

    static func toGamma(_ v: Double) -> Double {
        v <= 0.0031308 ? 12.92 * v : 1.055 * pow(v, 1.0 / 2.4) - 0.055
    }
}

public struct DshAccent: Sendable, Equatable, Identifiable {
    public let id: String
    public let labelZh: String
    public let seed: DshRGB
    public let pressed: DshRGB
    public let container: DshRGB
    public let onContainer: DshRGB
    public let bubble: DshRGB
    public let glow: DshRGB
    public let seedDark: DshRGB
    public let pressedDark: DshRGB
    public let onSeedDark: DshRGB
    public let containerDark: DshRGB
    public let onContainerDark: DshRGB
    public let bubbleDark: DshRGB
    public let glowDark: DshRGB
    public let tintHue: Double
    public let tintChroma: Double
    public let haze: DshRGB
    public let hazeDark: DshRGB

    public static let baseHue = 264.0
    public static let customId = "custom"

    public func seedColor(dark: Bool) -> DshRGB { dark ? seedDark : seed }
    public func containerColor(dark: Bool) -> DshRGB { dark ? containerDark : container }
    public func onContainerColor(dark: Bool) -> DshRGB { dark ? onContainerDark : onContainer }
    public func bubbleColor(dark: Bool) -> DshRGB { dark ? bubbleDark : bubble }
    public func glowColor(dark: Bool) -> DshRGB { dark ? glowDark : glow }
    public func hazeColor(dark: Bool) -> DshRGB { dark ? hazeDark : haze }

    public func backdropTop(dark: Bool) -> DshRGB {
        let base = dark ? DshRGB(hex: 0x1D222C) : DshRGB(hex: 0xEBF1FE)
        return DshOklch.retint(base, hueShift: tintHue - Self.baseHue, chromaScale: tintChroma)
    }

    public func backdropBottom(dark: Bool) -> DshRGB {
        let base = dark ? DshRGB(hex: 0x171921) : DshRGB(hex: 0xF6F7FC)
        return DshOklch.retint(base, hueShift: tintHue - Self.baseHue, chromaScale: tintChroma)
    }

    public static let mist = DshAccent(
        id: "mist", labelZh: "雾蓝",
        seed: DshRGB(hex: 0x4B67B4), pressed: DshRGB(hex: 0x3D569D),
        container: DshRGB(hex: 0xDEE8FF), onContainer: DshRGB(hex: 0x213262),
        bubble: DshRGB(hex: 0xD9E4FD), glow: DshRGB(hex: 0xABC3FC),
        seedDark: DshRGB(hex: 0x97B1F0), pressedDark: DshRGB(hex: 0x859EDC),
        onSeedDark: DshRGB(hex: 0x121C34), containerDark: DshRGB(hex: 0x2E3C5F),
        onContainerDark: DshRGB(hex: 0xD8E1F6), bubbleDark: DshRGB(hex: 0x293144),
        glowDark: DshRGB(hex: 0x51679D), tintHue: baseHue, tintChroma: 1.0,
        haze: DshRGB(hex: 0xD5CBEB), hazeDark: DshRGB(hex: 0x514765)
    )

    public static let daiqing = DshAccent(
        id: "daiqing", labelZh: "黛青",
        seed: DshRGB(hex: 0x236185), pressed: DshRGB(hex: 0x145071),
        container: DshRGB(hex: 0xDBEAF5), onContainer: DshRGB(hex: 0x123950),
        bubble: DshRGB(hex: 0xD6E7F3), glow: DshRGB(hex: 0xA2CAE5),
        seedDark: DshRGB(hex: 0x8CB9D7), pressedDark: DshRGB(hex: 0x79A6C4),
        onSeedDark: DshRGB(hex: 0x0D1F2B), containerDark: DshRGB(hex: 0x274152),
        onContainerDark: DshRGB(hex: 0xD5E3ED), bubbleDark: DshRGB(hex: 0x26333C),
        glowDark: DshRGB(hex: 0x466E88), tintHue: 238.0, tintChroma: 0.9,
        haze: DshRGB(hex: 0xC7D0EC), hazeDark: DshRGB(hex: 0x444C66)
    )

    public static let dusk = DshAccent(
        id: "dusk", labelZh: "暮紫",
        seed: DshRGB(hex: 0x726291), pressed: DshRGB(hex: 0x61517D),
        container: DshRGB(hex: 0xEAE5F4), onContainer: DshRGB(hex: 0x392F4C),
        bubble: DshRGB(hex: 0xE6E1F1), glow: DshRGB(hex: 0xC8BDE1),
        seedDark: DshRGB(hex: 0xB8ABD2), pressedDark: DshRGB(hex: 0xA598BF),
        onSeedDark: DshRGB(hex: 0x1F1A29), containerDark: DshRGB(hex: 0x40394F),
        onContainerDark: DshRGB(hex: 0xE2DEEC), bubbleDark: DshRGB(hex: 0x332F3B),
        glowDark: DshRGB(hex: 0x6D6284), tintHue: 295.0, tintChroma: 0.85,
        haze: DshRGB(hex: 0xE6C7D7), hazeDark: DshRGB(hex: 0x5F4353)
    )

    public static let turquoise = DshAccent(
        id: "turquoise", labelZh: "松石",
        seed: DshRGB(hex: 0x34766F), pressed: DshRGB(hex: 0x296760),
        container: DshRGB(hex: 0xDBECE9), onContainer: DshRGB(hex: 0x123D39),
        bubble: DshRGB(hex: 0xD6E8E6), glow: DshRGB(hex: 0xA3CEC8),
        seedDark: DshRGB(hex: 0x8DBEB7), pressedDark: DshRGB(hex: 0x7BABA4),
        onSeedDark: DshRGB(hex: 0x0D211F), containerDark: DshRGB(hex: 0x274340),
        onContainerDark: DshRGB(hex: 0xD6E5E2), bubbleDark: DshRGB(hex: 0x263533),
        glowDark: DshRGB(hex: 0x47726D), tintHue: 190.0, tintChroma: 0.7,
        haze: DshRGB(hex: 0xB9D7E3), hazeDark: DshRGB(hex: 0x34525E)
    )

    public static let amber = DshAccent(
        id: "amber", labelZh: "琥珀",
        seed: DshRGB(hex: 0x8D6636), pressed: DshRGB(hex: 0x7A5528),
        container: DshRGB(hex: 0xF2E6D9), onContainer: DshRGB(hex: 0x483011),
        bubble: DshRGB(hex: 0xEEE2D3), glow: DshRGB(hex: 0xDCBE9D),
        seedDark: DshRGB(hex: 0xCCAC87), pressedDark: DshRGB(hex: 0xB99975),
        onSeedDark: DshRGB(hex: 0x271A0C), containerDark: DshRGB(hex: 0x4C3A25),
        onContainerDark: DshRGB(hex: 0xEADFD3), bubbleDark: DshRGB(hex: 0x392F24),
        glowDark: DshRGB(hex: 0x7F6343), tintHue: 75.0, tintChroma: 0.75,
        haze: DshRGB(hex: 0xEAC8C1), hazeDark: DshRGB(hex: 0x64443D)
    )

    public static let graphite = DshAccent(
        id: "graphite", labelZh: "石墨",
        seed: DshRGB(hex: 0x2C2E32), pressed: DshRGB(hex: 0x1D1F23),
        container: DshRGB(hex: 0xE3E6EC), onContainer: DshRGB(hex: 0x2C2E32),
        bubble: DshRGB(hex: 0xE0E3E8), glow: DshRGB(hex: 0xBBBEC3),
        seedDark: DshRGB(hex: 0xE5E8ED), pressedDark: DshRGB(hex: 0xCED1D6),
        onSeedDark: DshRGB(hex: 0x191B1E), containerDark: DshRGB(hex: 0x3B3D41),
        onContainerDark: DshRGB(hex: 0xDEE1E7), bubbleDark: DshRGB(hex: 0x2E3034),
        glowDark: DshRGB(hex: 0x616368), tintHue: 262.0, tintChroma: 0.25,
        haze: DshRGB(hex: 0xCED1D6), hazeDark: DshRGB(hex: 0x4A4D52)
    )

    public static let presets: [DshAccent] = [.mist, .daiqing, .dusk, .turquoise, .amber, .graphite]

    public static func preset(id: String?) -> DshAccent {
        presets.first { $0.id == id } ?? .mist
    }

    public static func contrastRatio(_ a: DshRGB, _ b: DshRGB) -> Double {
        let la = a.relativeLuminance
        let lb = b.relativeLuminance
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    public static func derive(from pick: DshRGB, id: String = customId, labelZh: String = "自定义") -> DshAccent {
        let o = DshOklch.fromRGB(pick)
        let c = min(o.c, 0.13)
        let h = o.h
        let k = min(1.0, c / 0.1255)
        let tintChroma = 0.8 * k
        func tone(_ l: Double, _ ratio: Double) -> DshRGB {
            DshOklch(l: l, c: c * ratio, h: h).toRGB()
        }
        func guardContrast(_ start: DshOklch, dark: Bool, surface: DshRGB, onAccent: DshRGB) -> DshRGB {
            func ok(_ col: DshRGB) -> Bool {
                contrastRatio(col, surface) >= 3.0 && contrastRatio(onAccent, col) >= 4.5
            }
            let first = start.toRGB()
            if ok(first) { return first }
            var pass = dark ? 1.0 : 0.0
            var fail = start.l
            for _ in 0..<24 {
                let mid = (pass + fail) / 2.0
                if ok(DshOklch(l: mid, c: start.c, h: start.h).toRGB()) { pass = mid } else { fail = mid }
            }
            return DshOklch(l: pass, c: start.c, h: start.h).toRGB()
        }
        let onSeedDark = tone(0.231, 0.39)
        let lightL = min(max(o.l, 0.30), 0.60)
        let seed = guardContrast(DshOklch(l: lightL, c: c, h: h), dark: false, surface: DshRGB(hex: 0xDFE4EE), onAccent: DshRGB(hex: 0xFFFFFF))
        let seedDark = guardContrast(DshOklch(l: min(0.93, lightL + 0.234), c: c * 0.76, h: h), dark: true, surface: DshRGB(hex: 0x343944), onAccent: onSeedDark)
        let sl = DshOklch.fromRGB(seed).l
        let sdl = DshOklch.fromRGB(seedDark).l
        return DshAccent(
            id: id, labelZh: labelZh,
            seed: seed, pressed: tone(sl - 0.06, 0.95),
            container: tone(0.93, 0.26), onContainer: tone(0.33, 0.70),
            bubble: tone(0.918, 0.29), glow: tone(0.819, 0.68),
            seedDark: seedDark, pressedDark: tone(sdl - 0.06, 0.76),
            onSeedDark: onSeedDark, containerDark: tone(0.361, 0.51),
            onContainerDark: tone(0.909, 0.24), bubbleDark: tone(0.314, 0.29),
            glowDark: tone(0.52, 0.72), tintHue: h, tintChroma: tintChroma,
            haze: DshOklch(l: 0.86, c: 0.045 * k, h: (h + 33.0).truncatingRemainder(dividingBy: 360.0)).toRGB(),
            hazeDark: DshOklch(l: 0.42, c: 0.05 * k, h: (h + 33.0).truncatingRemainder(dividingBy: 360.0)).toRGB()
        )
    }
}
