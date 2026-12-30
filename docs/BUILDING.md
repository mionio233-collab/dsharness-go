# Android 构建

环境要求：Android Studio、JDK 25、Android SDK Platform 37.1（或 36+）、Android NDK `28.2.13676358`、CMake `3.31.6` 与 Android SDK Build Tools。应用最低支持 Android 12（API 31，默认构建 `arm64-v8a` 含端侧 `llama.cpp`、`stable-diffusion.cpp` 与 `sherpa-onnx`）。

1. 克隆本仓库，在 Android Studio 中打开根目录。
2. 安装对应 SDK / NDK / CMake，将 SDK 路径写入本机 `local.properties`（`sdk.dir=...`），或设置 `ANDROID_HOME`。
3. 执行：

```sh
./gradlew :shared-core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Windows 可使用 `gradlew.bat`。调试构建输出位于 `app/build/outputs/apk/debug/`。首次构建需要网络下载 Gradle 和 Maven 依赖；如需跳过本地原生引擎编译（仅打包纯 Kotlin/JVM 逻辑），可传入 `-PdshAbi=armeabi-v7a`。

Release 构建：`./gradlew :app:assembleRelease`（未配置专用签名时生成未签名 Release 包；维护者发布正式签名包时传入 `-PdshSigningProperties=... -PdshRequireDedicatedSigning=true`）。签名密钥、令牌和 API Key 不提交仓库，使用自有发布密钥时也可在 Android Studio 的 Generate Signed Bundle / APK 中配置。

API 供应商配置保存在 Android Keystore 支持的加密存储中。不要把真实密钥写进代码、测试或日志。测试使用 MockWebServer 和本地测试数据，无需真实供应商账户。
