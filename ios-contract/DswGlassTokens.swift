// Auto-generated from design-tokens/glass-tokens.json — DO NOT EDIT BY HAND.
// Ready for SwiftUI + iOS 26 .glassEffect() / Metal fallback integration.
import Foundation

public enum DswGlassVariant: String, Sendable {
    case clear
    case tinted
}

public struct DswGlassMaterialSpec: Sendable {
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
}

public struct DswSpringSpec: Sendable {
    public let stiffness: Double
    public let dampingRatio: Double
}

public enum DswGlassTokens {
    public static let chrome = DswGlassMaterialSpec(variant: .clear, blurPt: 12.0, bevelPt: 14.0, ior: 1.48, dispersion: 0.02, rimOpacityLight: 0.88, rimOpacityDark: 0.52, specularLight: 0.78, specularDark: 0.6, tintAlphaLight: 0.22, tintAlphaDark: 0.16, saturation: 1.32, cornerRadiusPt: 28.0)
    public static let floating = DswGlassMaterialSpec(variant: .clear, blurPt: 16.0, bevelPt: 18.0, ior: 1.52, dispersion: 0.024, rimOpacityLight: 0.92, rimOpacityDark: 0.58, specularLight: 0.84, specularDark: 0.64, tintAlphaLight: 0.46, tintAlphaDark: 0.26, saturation: 1.44, cornerRadiusPt: 28.0)
    public static let card = DswGlassMaterialSpec(variant: .tinted, blurPt: 14.0, bevelPt: 11.0, ior: 1.36, dispersion: 0.01, rimOpacityLight: 0.76, rimOpacityDark: 0.36, specularLight: 0.54, specularDark: 0.38, tintAlphaLight: 0.56, tintAlphaDark: 0.3, saturation: 1.24, cornerRadiusPt: 20.0)
    public static let sheet = DswGlassMaterialSpec(variant: .tinted, blurPt: 28.0, bevelPt: 14.0, ior: 1.34, dispersion: 0.008, rimOpacityLight: 0.72, rimOpacityDark: 0.38, specularLight: 0.48, specularDark: 0.34, tintAlphaLight: 0.82, tintAlphaDark: 0.78, saturation: 1.22, cornerRadiusPt: 28.0)
    public static let pill = DswGlassMaterialSpec(variant: .clear, blurPt: 10.0, bevelPt: 14.0, ior: 1.5, dispersion: 0.022, rimOpacityLight: 0.9, rimOpacityDark: 0.54, specularLight: 0.8, specularDark: 0.62, tintAlphaLight: 0.44, tintAlphaDark: 0.24, saturation: 1.4, cornerRadiusPt: 100.0)

    public static let pressSpring = DswSpringSpec(stiffness: 520.0, dampingRatio: 0.64)
    public static let lensTravelSpring = DswSpringSpec(stiffness: 380.0, dampingRatio: 0.74)
    public static let mergeSpring = DswSpringSpec(stiffness: 320.0, dampingRatio: 0.72)
    public static let dragReturnSpring = DswSpringSpec(stiffness: 420.0, dampingRatio: 0.6)
}
