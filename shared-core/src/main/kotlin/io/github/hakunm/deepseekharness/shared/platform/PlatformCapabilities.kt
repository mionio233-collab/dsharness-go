package io.github.hakunm.deepseekharness.shared.platform

import kotlinx.serialization.Serializable

/**
 * Cross-platform capability contract separating Android-specific OS features
 * (Accessibility Phone Agent, MediaProjection, AGSL shaders) from future iOS
 * counterparts (App Intents, Live Activities, iOS 26 .glassEffect, Metal inference).
 */
@Serializable
enum class PlatformKind {
    ANDROID,
    IOS,
}

@Serializable
enum class GlassRenderTier {
    /** Tier 1: Lightweight tinted frost fallback (API 26-30 / Reduce Transparency / Slim Mode). */
    LIGHTWEIGHT_FALLBACK,
    /** Tier 2: Real-time blur + Fresnel rim simulation (API 31-32 / iOS 17-25 Material). */
    REALTIME_BLUR,
    /** Tier 3: Full refractive optical shader (Android 13+ AGSL / iOS 26+ .glassEffect). */
    OPTICAL_REFRACTION,
}

@Serializable
data class PlatformCapabilities(
    val platform: PlatformKind,
    val osApiLevel: Int,
    val supportsPhoneAutomation: Boolean,
    val supportsLiveActivities: Boolean,
    val supportsOnDeviceLlm: Boolean,
    val supportsOnDeviceDiffusion: Boolean,
    val maxGlassRenderTier: GlassRenderTier,
) {
    companion object {
        fun android(apiLevel: Int, hasArm64: Boolean = true): PlatformCapabilities = PlatformCapabilities(
            platform = PlatformKind.ANDROID,
            osApiLevel = apiLevel,
            supportsPhoneAutomation = true,
            supportsLiveActivities = false,
            supportsOnDeviceLlm = hasArm64,
            supportsOnDeviceDiffusion = hasArm64,
            maxGlassRenderTier = when {
                apiLevel >= 33 -> GlassRenderTier.OPTICAL_REFRACTION
                apiLevel >= 31 -> GlassRenderTier.REALTIME_BLUR
                else -> GlassRenderTier.LIGHTWEIGHT_FALLBACK
            },
        )

        fun ios(iosMajorVersion: Int): PlatformCapabilities = PlatformCapabilities(
            platform = PlatformKind.IOS,
            osApiLevel = iosMajorVersion,
            supportsPhoneAutomation = false,
            supportsLiveActivities = iosMajorVersion >= 16,
            supportsOnDeviceLlm = true,
            supportsOnDeviceDiffusion = true,
            maxGlassRenderTier = when {
                iosMajorVersion >= 26 -> GlassRenderTier.OPTICAL_REFRACTION
                iosMajorVersion >= 17 -> GlassRenderTier.REALTIME_BLUR
                else -> GlassRenderTier.LIGHTWEIGHT_FALLBACK
            },
        )
    }
}

/** Platform-agnostic secure key-value contract (Android Keystore <-> iOS Keychain). */
interface SecureKeyValueVault {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun remove(key: String)
}
