import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val signingFile = providers.gradleProperty("dshSigningProperties").orNull
    ?.let(::file)
    ?: listOf(
        rootProject.file("../.secrets/deepseek-harness-android/signing.properties"),
        rootProject.file("../../.secrets/deepseek-harness-android/signing.properties"),
    ).firstOrNull { it.isFile }
    ?: rootProject.file("../.secrets/deepseek-harness-android/signing.properties")
val signingValues = Properties().apply {
    signingFile.takeIf { it.isFile }?.inputStream()?.use(::load)
}
val hasDedicatedSigning = signingValues.isNotEmpty()

val dshTargetAbi = providers.gradleProperty("dshAbi").orNull?.trim()?.takeIf { it.isNotEmpty() } ?: "arm64-v8a"
val skipNativeBuild = dshTargetAbi == "armeabi-v7a"

android {
    namespace = "io.github.hakunm.deepseekharness"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.hakunm.deepseekharness"
        minSdk = 31
        targetSdk = 36
        versionCode = 10313
        versionName = "1.3.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        // llama.cpp is compiled from app/src/main/cpp (vendored tag b11609) for 64-bit targets.
        ndk { abiFilters += dshTargetAbi }
        if (!skipNativeBuild) {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
                    val isWindows = System.getProperty("os.name").startsWith("Windows")
                    val hostTools = providers.gradleProperty("dshHostTools").orNull
                        ?: if (isWindows) {
                            listOf(
                                "${System.getProperty("user.home")}/.local/dsh-host-tools/w64devkit/bin",
                                "C:/tmp/dsh-host-tools/w64devkit/bin",
                                "C:/msys64/ucrt64/bin",
                                "C:/w64devkit/bin"
                            ).firstOrNull { file("$it/gcc.exe").isFile && file("$it/g++.exe").isFile }
                                ?: error("Install a Windows host GCC toolchain and set dshHostTools in gradle.properties to its bin directory.")
                        } else null
                    hostTools?.let { host ->
                        val hostPath = file(host).invariantSeparatorsPath
                        val cName = if (isWindows) "gcc.exe" else "gcc"
                        val cxxName = if (isWindows) "g++.exe" else "g++"
                        if (file("$hostPath/$cName").isFile && file("$hostPath/$cxxName").isFile) {
                            arguments += listOf("-DHOST_C_COMPILER=$hostPath/$cName", "-DHOST_CXX_COMPILER=$hostPath/$cxxName")
                        }
                    }
                    cppFlags += listOf("-O3")
                }
            }
        }
    }

    if (!skipNativeBuild) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                // The host shader generator cannot configure inside Windows MAX_PATH-sized session paths.
                buildStagingDirectory = file(providers.gradleProperty("dshNativeBuildDir").orElse(
                    "${System.getProperty("user.home")}/.cache/dsh-native/${rootDir.absolutePath.hashCode().toUInt()}"
                ).get())
                version = "3.31.6"
            }
        }
    }

    signingConfigs {
        if (signingValues.isNotEmpty()) {
            create("dedicated") {
                val rawStorePath = signingValues.getProperty("storeFile").orEmpty()
                val directStore = file(rawStorePath)
                storeFile = if (directStore.isFile) {
                    directStore
                } else {
                    val fileName = rawStorePath.replace('\\', '/').substringAfterLast('/')
                    signingFile.parentFile?.resolve(fileName)?.takeIf { it.isFile } ?: directStore
                }
                storePassword = signingValues.getProperty("storePassword")
                keyAlias = signingValues.getProperty("keyAlias")
                keyPassword = signingValues.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("dedicated")
        }
        getByName("debug") {
            // Device workspace tests must never target the user's regular app package.
            if (providers.gradleProperty("dshWorkspaceTestIsolation").orNull == "true") {
                applicationIdSuffix = ".workspacetest"
            }
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures.compose = true
    buildFeatures.buildConfig = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

val requireDedicatedSigning = providers.gradleProperty("dshRequireDedicatedSigning").orNull == "true"

val verifyDedicatedReleaseSigning = tasks.register("verifyDedicatedReleaseSigning") {
    group = "verification"
    description = "Requires the project-specific signing key when dshRequireDedicatedSigning=true."
    inputs.property("dedicatedSigningConfigured", hasDedicatedSigning)
    inputs.property("requireDedicatedSigning", requireDedicatedSigning)
    doLast {
        if (inputs.properties["requireDedicatedSigning"] == true) {
            check(inputs.properties["dedicatedSigningConfigured"] == true) {
                "Dedicated signing config is required. Set dshSigningProperties."
            }
        }
    }
}

tasks.configureEach {
    if (name == "packageRelease" || name == "bundleRelease") {
        dependsOn(verifyDedicatedReleaseSigning)
    }
}

dependencies {
    implementation(project(":shared-core"))
    implementation(project(":sdnative"))
    implementation(libs.androidx.core.ktx)
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.markdown.renderer.m3)
    // Offline QR decoding and camera lifecycle; no Google Play Services or network upload.
    implementation(libs.zxing.embedded)
    // NEORUAA/Glasmio 0.1.7 — 1:1 iOS 27 Liquid Glass rendering pipeline, Apple native controls & SF Symbols.
    implementation(libs.glasmio.core)
    implementation(libs.glasmio.glass)
    implementation(libs.glasmio.ui)
    implementation(libs.glasmio.icons)
    implementation(libs.glasmio.preference)
    // k2-fsa/sherpa-onnx v1.13.8 (Apache-2.0, exact same version as iOS) — pure on-device offline SenseVoice ASR (no GMS / no API key!).
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.work:work-testing:2.10.1")
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.mockwebserver)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
