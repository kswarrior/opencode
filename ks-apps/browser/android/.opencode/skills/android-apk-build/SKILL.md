---
name: android-apk-build
description: Build, package, and sign the KS Portal Android APK with the Android SDK command-line tools (aapt2, javac, d8, zipalign, apksigner). Use when asked to build or rebuild the APK, compile after Java or resource changes, produce the release/ks-portal_*.apk artifact, or prepare an APK for install or device testing. The project has no Gradle files - never add Gradle or other build scaffolding unless explicitly asked.
license: MIT
compatibility: opencode
metadata:
  opencode/slash: "true"
---

# Build the KS Portal APK

Single-module, dependency-free app (`app/src/main`, package `com.ks.android.portal`, minSdk 21, targetSdk 35). There is no Gradle; the APK is produced with the SDK build-tools directly. Run every command from the project root, `ks-apps/browser/android` (the folder containing `app/`).

## Full pipeline (verified)

```bash
SDK="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
BT="$SDK/build-tools/35.0.1"          # any installed build-tools works
PLATFORM="$SDK/platforms/android-35"  # matches targetSdkVersion 35
SRC="app/src/main"
OUT="build"

rm -rf "$OUT/flat" "$OUT/classes" "$OUT/dex" "$OUT/gen"
mkdir -p "$OUT/flat" "$OUT/classes" "$OUT/dex" "$OUT/gen"

# 1. Compile resources
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/flat/res.zip"

# 2. Link resources + manifest + assets, generate R.java
"$BT/aapt2" link -o "$OUT/base.apk" \
  -I "$PLATFORM/android.jar" \
  --manifest "$SRC/AndroidManifest.xml" \
  -A "$SRC/assets" \
  --java "$OUT/gen" \
  "$OUT/flat/res.zip"

# 3. Compile Java (project + generated R.java)
javac -source 8 -target 8 -Xlint:-options \
  -classpath "$PLATFORM/android.jar" \
  -d "$OUT/classes" \
  $(find "$SRC/java" "$OUT/gen" -name '*.java')

# 4. Dex
"$BT/d8" --min-api 21 --lib "$PLATFORM/android.jar" \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

# 5. Put classes.dex into the APK
(cd "$OUT/dex" && zip -q -u ../base.apk classes.dex)

# 6. Align
"$BT/zipalign" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

# 7. Sign with the release keystore (GitHub Actions secret first, local file fallback)
KS_PASS="${KS_KEYSTORE_PASSWORD:-android}"
KS_ALIAS="${KS_KEY_ALIAS:-androiddebugkey}"

if [ -n "${KS_KEYSTORE_B64:-}" ]; then
  KS_KEY_DIR="$(mktemp -d)"
  trap 'rm -rf "$KS_KEY_DIR"' EXIT
  printf '%s' "$KS_KEYSTORE_B64" | base64 -d > "$KS_KEY_DIR/release.keystore"
  chmod 600 "$KS_KEY_DIR/release.keystore"
  KEYSTORE="$KS_KEY_DIR/release.keystore"
else
  KEYSTORE="release/ks-portal-release.keystore"
  [ -f "$KEYSTORE" ] || { echo "Missing $KEYSTORE and KS_KEYSTORE_B64 is unset - never generate a new key"; exit 1; }
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --ks-key-alias "$KS_ALIAS" \
  --out "$OUT/signed.apk" "$OUT/aligned.apk"
```

`build/signed.apk` is the installable result; `apksigner` also writes `build/signed.apk.idsig` (v4 signature, default). The skill `android-device-test` installs it.

## Signing secrets (GitHub Actions / environment)

GitHub Actions secrets are text, so the keystore is stored Base64-encoded and exposed to the build as environment variables. Secrets are not automatically injected into the agent, so `.github/workflows/test.yml` must map them into the `Start OpenCode Web UI` step (or the build step) like this:

```yaml
- name: Start OpenCode Web UI
  env:
    OPENCODE_PASSWORD: ${{ secrets.OPENCODE_PASSWORD }}
    KS_KEYSTORE_B64: ${{ secrets.KS_KEYSTORE_B64 }}
    KS_KEYSTORE_PASSWORD: ${{ secrets.KS_KEYSTORE_PASSWORD }}
    KS_KEY_ALIAS: ${{ secrets.KS_KEY_ALIAS }}
```

| Secret / env var | Meaning | Current value / default |
| --- | --- | --- |
| `KS_KEYSTORE_B64` | Base64 text of `release/ks-portal-release.keystore` | `base64 -w0 release/ks-portal-release.keystore` |
| `KS_KEYSTORE_PASSWORD` | keystore and key password | `android` |
| `KS_KEY_ALIAS` | signing key alias | `androiddebugkey` |

- When `KS_KEYSTORE_B64` is set, the signing step decodes it to a temporary `chmod 600` file and deletes it when the shell exits. When unset (local development), it falls back to `release/ks-portal-release.keystore`.
- Never print, log, commit, or paste the Base64 value, decoded keystore, or secret env values. Do not add `set -x` around signing.
- Always verify the certificate SHA-256 after signing is unchanged: `12f90a26d758e418247942a76f8ff005a81a805a5f7726cabac54f5f298a1f0a`.
- If the keystore password or alias is changed later, update the `KS_KEYSTORE_B64`, `KS_KEYSTORE_PASSWORD`, and `KS_KEY_ALIAS` secrets together. Changing the password does not change the signing certificate or update compatibility.

## GitHub Release assets

The monitor workflow should upload changed KS Portal APK assets to the `ks-release` GitHub Release with `--clobber`; include these pathspecs in its release asset collection:

```text
ks-apps/browser/android/release/ks-portal_*.apk
ks-apps/browser/android/release/ks-portal_*.apk.idsig
```

Never upload `ks-portal-release.keystore` or any Base64 key file. Manual upload when authenticated:

```bash
gh release upload ks-release \
  release/ks-portal_<version>.apk \
  release/ks-portal_<version>.apk.idsig \
  --clobber
```

## Verify

```bash
"$BT/apksigner" verify --print-certs "$OUT/signed.apk"
"$BT/aapt2" dump badging "$OUT/signed.apk" | head -6   # package, versionName, min/target SDK
unzip -l "$OUT/signed.apk" | grep -E "classes.dex|portal.html|resources.arsc"
```

## Release checklist

When producing a versioned release, always do all of these:

1. Bump `versionCode` and `versionName` together in `app/src/main/AndroidManifest.xml:4-5`.
2. Build and sign with the pipeline above, then copy `build/signed.apk` to `release/ks-portal_<versionName>.apk` and `build/signed.apk.idsig` to `release/ks-portal_<versionName>.apk.idsig`. Keep older release APKs.
3. Add a new release section at the top of `release/changelog.md` (newest first) with the version, date, and complete user-facing changes.
4. Update `release/update.json` with the new `versionCode`, `versionName`, `apkUrl` pointing to `release/ks-portal_<versionName>.apk` on the `main` raw URL, `changelogUrl` pointing to `release/changelog.md` on the `main` raw URL, `sha256` from `sha256sum release/ks-portal_<versionName>.apk`, and `publishedAt`. Never put inline changelog text in `update.json`.
5. Verify the APK, checksum, and JSON before finishing.

## Rules and gotchas

- Never introduce Gradle files (`build.gradle`, `settings.gradle`, wrapper) or third-party dependencies; the app uses only the Android framework and `org.json`.
- `R.java` is generated by `aapt2 link --java` into `build/gen` - never hand-write or commit it.
- Keep `-A "$SRC/assets"`; without it `assets/portal.html` is missing and the home page is blank.
- Keep `-source 8 -target 8` for javac and `--min-api 21` for d8 to match `minSdkVersion 21`.
- If `zip` is unavailable, run `"$BT/aapt" add "$OUT/base.apk" classes.dex` from inside `build/dex` instead of step 5.
- Follow the release checklist above for every version bump: manifest `versionName`/`versionCode`, `release/ks-portal_<versionName>.apk` (+ `.idsig`), `release/changelog.md`, and `release/update.json` (including its `sha256`) must all match the new version.
- `release/ks-portal-release.keystore` is the permanent signing key (storepass/keypass `android`, alias `androiddebugkey`). Its Base64 copy lives in the `KS_KEYSTORE_B64` GitHub Actions secret. Never delete, regenerate, or replace either copy, and never sign with `~/.android/debug.keystore`: Android only updates an installed app when the certificate matches, so a changed key forces users to uninstall.
- When only resources changed, steps 1-7 still run fine and are cheap (a few seconds); there is no incremental cache worth maintaining.
