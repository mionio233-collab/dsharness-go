plugins {
    // Same AGP artifact as :app's application plugin (already on the root classpath).
    id("com.android.library")
}

val dshTargetAbi = providers.gradleProperty("dshAbi").orNull?.trim()?.takeIf { it.isNotEmpty() } ?: "arm64-v8a"
val skipNativeBuild = dshTargetAbi == "armeabi-v7a"

// Native-only module: builds libdsh_sd.so (stable-diffusion.cpp) for on-device image generation.
// Kept apart from :app's llama.cpp build because both vendor their own ggml.
android {
    namespace = "io.github.hakunm.deepseekharness.sdnative"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += dshTargetAbi }
        if (!skipNativeBuild) {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
                    cppFlags += listOf("-O3")
                }
            }
        }
    }

    if (!skipNativeBuild) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                // Windows MAX_PATH: keep the CMake staging tree outside the long session path.
                buildStagingDirectory = file(providers.gradleProperty("dshSdNativeBuildDir").orElse(
                    "${System.getProperty("user.home")}/.cache/dsh-sd-native/${rootDir.absolutePath.hashCode().toUInt()}"
                ).get())
                version = "3.31.6"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
