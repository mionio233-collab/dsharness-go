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
    public static let chrome = DswGlassMaterialSpec(variant: .clear, blurPt: 3.2, bevelPt: 16.0, ior: 1.54, dispersion: 0.022, rimOpacityLight: 0.96, rimOpacityDark: 0.64, specularLight: 0.92, specularDark: 0.72, tintAlphaLight: 0.1, tintAlphaDark: 0.14, saturation: 1.38, cornerRadiusPt: 28.0)
    public static let floating = DswGlassMaterialSpec(variant: .clear, blurPt: 10.0, bevelPt: 16.0, ior: 1.52, dispersion: 0.02, rimOpacityLight: 0.95, rimOpacityDark: 0.62, specularLight: 0.88, specularDark: 0.68, tintAlphaLight: 0.32, tintAlphaDark: 0.28, saturation: 1.34, cornerRadiusPt: 28.0)
    public static let card = DswGlassMaterialSpec(variant: .tinted, blurPt: 12.0, bevelPt: 12.0, ior: 1.4, dispersion: 0.01, rimOpacityLight: 0.86, rimOpacityDark: 0.46, specularLight: 0.68, specularDark: 0.48, tintAlphaLight: 0.4, tintAlphaDark: 0.24, saturation: 1.24, cornerRadiusPt: 20.0)
    public static let sheet = DswGlassMaterialSpec(variant: .tinted, blurPt: 26.0, bevelPt: 16.0, ior: 1.38, dispersion: 0.008, rimOpacityLight: 0.88, rimOpacityDark: 0.48, specularLight: 0.62, specularDark: 0.44, tintAlphaLight: 0.74, tintAlphaDark: 0.72, saturation: 1.2, cornerRadiusPt: 28.0)
    public static let pill = DswGlassMaterialSpec(variant: .clear, blurPt: 2.8, bevelPt: 15.0, ior: 1.54, dispersion: 0.022, rimOpacityLight: 0.96, rimOpacityDark: 0.64, specularLight: 0.9, specularDark: 0.7, tintAlphaLight: 0.11, tintAlphaDark: 0.15, saturation: 1.38, cornerRadiusPt: 100.0)

    public static let pressSpring = DswSpringSpec(stiffness: 520.0, dampingRatio: 0.64)
    public static let lensTravelSpring = DswSpringSpec(stiffness: 380.0, dampingRatio: 0.74)
    public static let mergeSpring = DswSpringSpec(stiffness: 320.0, dampingRatio: 0.72)
    public static let dragReturnSpring = DswSpringSpec(stiffness: 420.0, dampingRatio: 0.6)
}
