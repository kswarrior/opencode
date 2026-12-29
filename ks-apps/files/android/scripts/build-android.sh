#!/usr/bin/env bash
# Build, package and sign the KS Files release APK without Gradle.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
NDK="${KS_NDK:-$SDK/ndk/30.0.16248370}"
BT="${KS_BUILD_TOOLS:-$SDK/build-tools/35.0.1}"
PLATFORM="${KS_PLATFORM:-$SDK/platforms/android-34}"
ANDROID_JAR="$PLATFORM/android.jar"

if [ ! -x "$BT/aapt2" ]; then
  echo "error: aapt2 not found in $BT" >&2
  exit 1
fi
if [ ! -f "$ANDROID_JAR" ]; then
  echo "error: android.jar not found at $ANDROID_JAR" >&2
  exit 1
fi
if [ ! -d "$NDK" ]; then
  echo "error: Android NDK not found at $NDK" >&2
  exit 1
fi

export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export ANDROID_NDK="$NDK"
export ANDROID_NDK_HOME="$NDK"
export ANDROID_NDK_ROOT="$NDK"

VERSION="$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)"
OUT="build"
APK_NAME="ks-files_${VERSION}.apk"

# ABIs to build. Override with KS_ABIS="x86_64" for quick emulator builds.
# (32-bit armv7 is not included because Skia's prebuilt Android binaries do not
# cover it; arm64-v8a and x86_64 are available.)
if [ -n "${KS_ABIS:-}" ]; then
  read -r -a ABIS <<< "$KS_ABIS"
else
  ABIS=(arm64 x86_64)
fi

rm -rf "$OUT/flat" "$OUT/classes" "$OUT/dex" "$OUT/apk"
mkdir -p "$OUT/flat" "$OUT/classes" "$OUT/dex" "$OUT/apk/lib"

echo "==> Building Rust library for: ${ABIS[*]}"
for abi in "${ABIS[@]}"; do
  case "$abi" in
    arm64)
      target="aarch64-linux-android"
      jni_abi="arm64-v8a"
      ;;
    x86_64)
      target="x86_64-linux-android"
      jni_abi="x86_64"
      ;;
    *)
      echo "error: unknown ABI '$abi' (use arm64 or x86_64)" >&2
      exit 1
      ;;
  esac
  cargo build --release --target "$target" --lib
  mkdir -p "$OUT/apk/lib/$jni_abi"
  cp "target/$target/release/libks_files.so" "$OUT/apk/lib/$jni_abi/libks_files.so"
done

echo "==> Compiling Android resources and manifest"
"$BT/aapt2" compile --dir resources/res -o "$OUT/flat/res.zip"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest android/AndroidManifest.xml \
  "$OUT/flat/res.zip"

echo "==> Compiling content provider"
mapfile -t JAVA_SOURCES < <(find android/java -name '*.java')
javac -source 8 -target 8 -Xlint:-options \
  -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" \
  "${JAVA_SOURCES[@]}"

mapfile -t CLASS_FILES < <(find "$OUT/classes" -name '*.class')
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASS_FILES[@]}"

echo "==> Assembling APK"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -u "../unsigned.apk" classes.dex)
(cd "$OUT/apk" && zip -q -u -r "../unsigned.apk" lib)

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "==> Signing APK"
mkdir -p release
KEYSTORE="release/ks-files-release.keystore"
KS_ALIAS="${KS_KEY_ALIAS:-ksfiles}"
KS_PASS="${KS_KEYSTORE_PASSWORD:-ksfiles}"
if [ ! -f "$KEYSTORE" ]; then
  echo "    generating release keystore at $KEYSTORE"
  keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=KS Files, OU=Apps, O=KS, C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KS_PASS" \
  --out "$OUT/$APK_NAME" \
  "$OUT/aligned.apk"

"$BT/apksigner" verify --print-certs "$OUT/$APK_NAME"
cp "$OUT/$APK_NAME" "release/$APK_NAME"
if [ -f "$OUT/$APK_NAME.idsig" ]; then
  cp "$OUT/$APK_NAME.idsig" "release/$APK_NAME.idsig"
fi

echo "==> Built release/$APK_NAME"
"$BT/aapt2" dump badging "release/$APK_NAME" | head -8
unzip -l "release/$APK_NAME" | grep -E "classes.dex|libks_files.so|resources.arsc|AndroidManifest.xml"
