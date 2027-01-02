#!/usr/bin/env bash
# Builds real on-device iOS arm64 XCFrameworks for DSHarness Go:
# 1. onnxruntime.xcframework (MIT, prebuilt static iOS XCFramework)
# 2. sherpa-onnx.xcframework (Apache-2.0, SherpaOnnxC.framework for Kokoro + ZipVoice)
# 3. OmniVoice.xcframework (MIT, dynamic OmniVoice.framework with GGML + Apple Metal GPU)
set -euo pipefail

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
command -v cmake >/dev/null || { echo "未找到 cmake，请先安装 CMake" >&2; exit 1; }

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
IOS_APP_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$IOS_APP_DIR/Frameworks"
WORK_DIR="/tmp/dsh-native-voice-build"
JOBS="$(sysctl -n hw.ncpu 2>/dev/null || echo 8)"

mkdir -p "$OUT_DIR" "$WORK_DIR"
echo "==> Using cmake: $(which cmake) ($(cmake --version | head -n 1))"
echo "==> Output dir:  $OUT_DIR"
echo "==> Parallelism: $JOBS"

# ---------------------------------------------------------------------------
# 1. Fetch & Build sherpa-onnx (v1.13.8, Apache-2.0) + prebuilt onnxruntime
# ---------------------------------------------------------------------------
SHERPA_DIR="$WORK_DIR/sherpa-onnx"
if [ ! -d "$SHERPA_DIR/.git" ]; then
  echo "==> Cloning k2-fsa/sherpa-onnx v1.13.8..."
  git clone --depth 1 --branch v1.13.8 https://github.com/k2-fsa/sherpa-onnx.git "$SHERPA_DIR"
fi

ORT_VERSION="$(grep -oE 'SHERPA_ONNX_ONNXRUNTIME_VERSION:-([0-9.]+)' "$SHERPA_DIR/build-ios.sh" | head -n 1 | cut -d- -f2)"
ORT_VERSION="${ORT_VERSION:-1.28.2}"
ORT_DIR="$WORK_DIR/ios-onnxruntime/$ORT_VERSION"

if [ ! -f "$ORT_DIR/onnxruntime.xcframework/ios-arm64/onnxruntime.framework/onnxruntime" ]; then
  echo "==> Downloading prebuilt onnxruntime v${ORT_VERSION} static iOS XCFramework..."
  mkdir -p "$ORT_DIR"
  ORT_ZIP="$WORK_DIR/onnxruntime-${ORT_VERSION}.zip"
  curl -fSL --retry 3 "https://github.com/csukuangfj/onnxruntime-libs/releases/download/v${ORT_VERSION}/onnxruntime-ios-static-xcframework-${ORT_VERSION}.xcframework.zip" -o "$ORT_ZIP"
  unzip -qo "$ORT_ZIP" -d "$ORT_DIR"
fi

if [ ! -d "$OUT_DIR/onnxruntime.xcframework" ]; then
  echo "==> Installing onnxruntime.xcframework..."
  rm -rf "$OUT_DIR/onnxruntime.xcframework"
  cp -R "$ORT_DIR/onnxruntime.xcframework" "$OUT_DIR/onnxruntime.xcframework"
fi

if [ ! -d "$OUT_DIR/sherpa-onnx.xcframework" ]; then
  echo "==> Building sherpa-onnx for iphoneos arm64 (OS64)..."
  SHERPA_BUILD="$WORK_DIR/sherpa-build-os64"
  SHERPA_INSTALL="$WORK_DIR/sherpa-install-os64"
  export SHERPA_ONNXRUNTIME_LIB_DIR="$ORT_DIR/onnxruntime.xcframework/ios-arm64"
  export SHERPA_ONNXRUNTIME_INCLUDE_DIR="$ORT_DIR/onnxruntime.xcframework/ios-arm64/onnxruntime.framework/Headers"

  cmake \
    -S "$SHERPA_DIR" \
    -B "$SHERPA_BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$SHERPA_DIR/toolchains/ios.toolchain.cmake" \
    -DPLATFORM=OS64 \
    -DENABLE_BITCODE=0 \
    -DENABLE_ARC=1 \
    -DENABLE_VISIBILITY=0 \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_INSTALL_PREFIX="$SHERPA_INSTALL" \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF \
    -DBUILD_PIPER_PHONMIZE_EXE=OFF \
    -DBUILD_PIPER_PHONMIZE_TESTS=OFF \
    -DBUILD_ESPEAK_NG_EXE=OFF \
    -DBUILD_ESPEAK_NG_TESTS=OFF \
    -DSHERPA_ONNX_ENABLE_PYTHON=OFF \
    -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_TESTS=OFF \
    -DSHERPA_ONNX_ENABLE_CHECK=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF \
    -DSHERPA_ONNX_ENABLE_JNI=OFF \
    -DSHERPA_ONNX_ENABLE_C_API=ON \
    -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF \
    -DDEPLOYMENT_TARGET=18.0

  cmake --build "$SHERPA_BUILD" -j "$JOBS"
  cmake --build "$SHERPA_BUILD" --target install

  # Merge all static archives built by sherpa-onnx into one clean framework archive
  STATIC_LIBS=()
  for f in \
    libkaldi-native-fbank-core.a \
    libkissfft-float.a \
    libsherpa-onnx-c-api.a \
    libsherpa-onnx-core.a \
    libsherpa-onnx-fstfar.a \
    libsherpa-onnx-fst.a \
    libsherpa-onnx-kaldifst-core.a \
    libkaldi-decoder-core.a \
    libucd.a \
    libpiper_phonemize.a \
    libespeak-ng.a \
    libssentencepiece_core.a; do
    if [ -f "$SHERPA_BUILD/lib/$f" ]; then
      STATIC_LIBS+=("$SHERPA_BUILD/lib/$f")
    fi
  done

  MERGED_SHERPA="$WORK_DIR/libsherpa-onnx-merged.a"
  rm -f "$MERGED_SHERPA"
  libtool -static -o "$MERGED_SHERPA" "${STATIC_LIBS[@]}"

  FW_DIR="$WORK_DIR/sherpa-fw/SherpaOnnxC.framework"
  rm -rf "$FW_DIR"
  mkdir -p "$FW_DIR/Headers/sherpa-onnx/c-api" "$FW_DIR/Modules"
  cp "$MERGED_SHERPA" "$FW_DIR/SherpaOnnxC"
  cp "$SHERPA_INSTALL/include/sherpa-onnx/c-api/c-api.h" "$FW_DIR/Headers/sherpa-onnx/c-api/"

  cat > "$FW_DIR/Modules/module.modulemap" << 'MEOF'
framework module SherpaOnnxC {
  header "sherpa-onnx/c-api/c-api.h"
  export *
}
MEOF

  cat > "$FW_DIR/Info.plist" << 'PEOF'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleIdentifier</key>
  <string>com.k2-fsa.sherpa-onnx</string>
  <key>CFBundleName</key>
  <string>SherpaOnnxC</string>
  <key>CFBundlePackageType</key>
  <string>FMWK</string>
  <key>CFBundleExecutable</key>
  <string>SherpaOnnxC</string>
  <key>CFBundleVersion</key>
  <string>1</string>
  <key>CFBundleShortVersionString</key>
  <string>1.13.8</string>
  <key>MinimumOSVersion</key>
  <string>18.0</string>
  <key>CFBundleSupportedPlatforms</key>
  <array>
    <string>iPhoneOS</string>
  </array>
</dict>
</plist>
PEOF

  rm -rf "$OUT_DIR/sherpa-onnx.xcframework"
  xcodebuild -create-xcframework \
    -framework "$FW_DIR" \
    -output "$OUT_DIR/sherpa-onnx.xcframework"
  echo "==> Built sherpa-onnx.xcframework!"
fi

# ---------------------------------------------------------------------------
# 2. Fetch & Build omnivoice.cpp (MIT, GGML + Apple Metal GPU)
# ---------------------------------------------------------------------------
OMNI_DIR="$WORK_DIR/omnivoice.cpp"
if [ ! -d "$OMNI_DIR/.git" ]; then
  echo "==> Cloning ServeurpersoCom/omnivoice.cpp (with ggml submodule)..."
  git clone --no-checkout --depth 1 https://github.com/ServeurpersoCom/omnivoice.cpp.git "$OMNI_DIR"
fi

OMNI_INFO="$OUT_DIR/OmniVoice.xcframework/ios-arm64/OmniVoice.framework/Info.plist"
OMNI_BUNDLE_VERSION=2
if [ ! -f "$OMNI_INFO" ] || [ "$(plutil -extract CFBundleVersion raw "$OMNI_INFO")" != "$OMNI_BUNDLE_VERSION" ]; then
  OMNIVOICE_COMMIT="c86095415d1b5d7983f8892799e0992a9dbce5e9"
  if ! git -C "$OMNI_DIR" cat-file -e "$OMNIVOICE_COMMIT"; then
    git -C "$OMNI_DIR" fetch --depth 1 origin "$OMNIVOICE_COMMIT"
  fi
  git -C "$OMNI_DIR" checkout --detach "$OMNIVOICE_COMMIT"
  git -C "$OMNI_DIR" -c http.version=HTTP/1.1 submodule update --init --recursive --depth 1
  # 权重加载完和退出时都会释放 GGUF，避免第二次释放误关 fd 0。
  OMNI_PATCH="$SCRIPT_DIR/omnivoice-gguf-fd.patch"
  if ! git -C "$OMNI_DIR" apply --reverse --check "$OMNI_PATCH" 2>/dev/null; then
    git -C "$OMNI_DIR" apply "$OMNI_PATCH"
  fi
  echo "==> Building OmniVoice.xcframework (iphoneos arm64 + Metal GPU)..."
  OMNI_BUILD="$WORK_DIR/omni-build-os64"
  EXPORT_FILE="$WORK_DIR/omnivoice.exports"
  printf '_ov_*\n' > "$EXPORT_FILE"

  cmake \
    -S "$OMNI_DIR" \
    -B "$OMNI_BUILD" \
    -G Xcode \
    -DCMAKE_SYSTEM_NAME=iOS \
    -DCMAKE_OSX_SYSROOT=iphoneos \
    -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=18.0 \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_XCODE_ATTRIBUTE_CODE_SIGNING_ALLOWED=NO \
    -DCMAKE_CXX_VISIBILITY_PRESET=hidden \
    -DCMAKE_C_VISIBILITY_PRESET=hidden \
    -DCMAKE_VISIBILITY_INLINES_HIDDEN=ON \
    -DOMNIVOICE_SHARED=ON \
    -DBUILD_SHARED_LIBS=OFF \
    -DGGML_BACKEND_DL=OFF \
    -DGGML_NATIVE=OFF \
    -DGGML_METAL=ON \
    -DGGML_METAL_EMBED_LIBRARY=ON \
    -DGGML_OPENMP=OFF \
    -DGGML_BUILD_TESTS=OFF \
    -DGGML_BUILD_EXAMPLES=OFF \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-exported_symbols_list,$EXPORT_FILE"

  cmake --build "$OMNI_BUILD" --config Release --target omnivoice --parallel "$JOBS"

  OMNI_DYLIB="$(find "$OMNI_BUILD" -name 'libomnivoice.dylib' | head -n 1)"
  if [ -z "$OMNI_DYLIB" ]; then
    echo "ERROR: libomnivoice.dylib not found!" >&2
    exit 1
  fi

  OMNI_FW="$WORK_DIR/omni-fw/OmniVoice.framework"
  rm -rf "$OMNI_FW"
  mkdir -p "$OMNI_FW/Headers" "$OMNI_FW/Modules"
  cp "$OMNI_DYLIB" "$OMNI_FW/OmniVoice"
  chmod 755 "$OMNI_FW/OmniVoice"
  install_name_tool -id "@rpath/OmniVoice.framework/OmniVoice" "$OMNI_FW/OmniVoice"
  cp "$OMNI_DIR/src/omnivoice.h" "$OMNI_FW/Headers/omnivoice.h"

  cat > "$OMNI_FW/Modules/module.modulemap" << 'MEOF'
framework module OmniVoice {
  header "omnivoice.h"
  export *
}
MEOF

  cat > "$OMNI_FW/Info.plist" << PEOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleIdentifier</key>
  <string>top.dsharnessgo.native.OmniVoice</string>
  <key>CFBundleName</key>
  <string>OmniVoice</string>
  <key>CFBundlePackageType</key>
  <string>FMWK</string>
  <key>CFBundleExecutable</key>
  <string>OmniVoice</string>
  <key>CFBundleVersion</key>
  <string>$OMNI_BUNDLE_VERSION</string>
  <key>CFBundleShortVersionString</key>
  <string>1.0.0</string>
  <key>MinimumOSVersion</key>
  <string>18.0</string>
  <key>CFBundleSupportedPlatforms</key>
  <array>
    <string>iPhoneOS</string>
  </array>
</dict>
</plist>
PEOF

  cat > "$OMNI_FW/PrivacyInfo.xcprivacy" << 'PRVEOF'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>NSPrivacyTracking</key>
  <false/>
  <key>NSPrivacyTrackingDomains</key>
  <array/>
  <key>NSPrivacyCollectedDataTypes</key>
  <array/>
  <key>NSPrivacyAccessedAPITypes</key>
  <array/>
</dict>
</plist>
PRVEOF

  rm -rf "$OUT_DIR/OmniVoice.xcframework"
  xcodebuild -create-xcframework \
    -framework "$OMNI_FW" \
    -output "$OUT_DIR/OmniVoice.xcframework"
  echo "==> Built OmniVoice.xcframework!"
fi

echo "==> ALL NATIVE VOICE FRAMEWORKS READY:"
ls -lh "$OUT_DIR"
