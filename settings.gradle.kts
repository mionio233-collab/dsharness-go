pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "dsh-android-app"
// Platform-agnostic pure-Kotlin core (design tokens, feature catalog, queue/timeline/terminal/workspace models).
// Ready for Kotlin Multiplatform iosArm64 / iosSimulatorArm64 XCFramework export without Android imports.
include(":shared-core")
include(":app")
// On-device image generation (stable-diffusion.cpp); separate module so its ggml stays isolated.
include(":sdnative")
