---
name: ks-mcpe-build
description: Use when building, rebuilding, patching, signing, or verifying the KS MCPL APK (com.ks.android.mcpe.launcher), including the new UI-only KS Start screen in app/source, the direct Minecraft launch in GameLauncher, the archived LeviLauncher 1.7.1 hybrid in app/old, dex injection, zipalign, and apksigner checks. Trigger on ks-mcpe-launcher, app/build.sh, app/source, KS MCPL 2.0.0, com.ks.android.mcpe.launcher, or hybrid/archive work in this repository.
---

# KS MCPL build

The project now has two trees:

- `app/source` - the **new app** (`2.0.0`, versionCode `20000`). It is a
  standalone UI-only build that keeps the KS Start screen: LoadingActivity,
  HomeActivity, and LaunchingActivity, plus the KS resources and the local 3D
  skin viewer. It has no LeviLauncher engine, no native libraries, and no
  engine pages.
- `app/old` - the **archived 1.0.15 hybrid** (LeviLauncher 1.7.1 engine plus
  KS UI). Keep it for reference. Never build or publish it unless the user
  explicitly asks; `app/build.sh` always builds `app/source`.

The application id is `com.ks.android.mcpe.launcher` and the product name is
**KS MCPL** (app label `KS MCPL`).

## Build

```bash
ANDROID_HOME=/usr/local/lib/android/sdk ks-mcpe-launcher/app/build.sh
```

`app/build.sh` delegates to `app/source/build.sh`, which:

1. Copies `app/source` into `WORKDIR` (default `/tmp/ks-mcpl-build`).
2. Writes `APP_VERSION` / `APP_VERSION_CODE` into `apktool.yml` and the
   manifest package.
3. Compiles `ui-src` with javac and d8 (`--min-api 28`) into the KS UI dex.
4. Builds with pinned apktool 3.0.3 (resources, manifest, assets, and the
   `smali_classes2` dex with the skin viewer/Kotlin/FCL helpers).
5. Injects the KS UI dex as `classes.dex` (or the next consecutive
   `classesN.dex`), zipaligns, signs, verifies, and writes the SHA-256.
6. Places the signed APK and checksum in `ks-mcpe-launcher/release/`.

Output:

```
ks-mcpe-launcher/release/KS-MCPL-<version>.apk
ks-mcpe-launcher/release/KS-MCPL-<version>.apk.sha256
```

Requirements: Java 21+, Python 3, curl, zip, Android build-tools (`aapt2`,
`d8`, `zipalign`, `apksigner`), and platform `android-35` or newer.

## Workspace layout

- `app/source/AndroidManifest.xml` - three KS activities only; LoadingActivity
  is the launcher.
- `app/source/res` - only the `ks_` resources: layouts (`ks_activity_*`,
  `ks_sign_in_dialog`, `ks_account_*`), drawables, launcher icon, colors,
  strings, and `KsTheme`.
- `app/source/ui-src` - the KS Java UI (`BaseActivity`, `LoadingActivity`,
  `HomeActivity`, `LaunchingActivity`, `GameLauncher`, `Res`,
  `EngineLauncher`). `GameLauncher` starts the installed
  Minecraft via a plain Android activity launch; `EngineLauncher` is only a
  fallback bridge for the optional feature pages.
- `app/source/smali_classes2` - `com/mio/skin` (3D preview),
  `com/tungsten/fclcore/util/skin` (skin normalization), and the Kotlin
  standard library. Copied from the archive; do not edit unless fixing the
  viewer.
- `app/source/assets/img/alex.png` - default skin used by the viewer.
- `app/old/source` - archived hybrid source of truth for 1.0.15. It still
  contains the engine smali, native libraries, and engine pages.
- `app/old/build.sh` - archived build entry point. Its `PROJECT_ROOT` points
  at the repo root; do not use it for new releases.
- `/tmp/ks-mcpl-build` - disposable copy and intermediate APKs.
- `/tmp/ks-mcpe-build` - work dir used by the archived build.
- `release/signing/ks-mcpe.keystore` and `credentials.env` - signing key,
  alias `ksmcpe`. Gitignored; back them up and never print the password.
  The build script uses this path automatically when `SIGNING_DIR` is not
  overridden. The keystore in this workspace signs the checked-in
  `release/*.apk` assets; verify its fingerprint with `keytool` before
  publishing instead of trusting a copied hash.

## Pinned inputs

| Input | Value |
| --- | --- |
| Apktool | `3.0.3`, SHA-256 `dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423` |
| Android build-tools | `37.0.0` |
| Compile platform | `android-35` |
| Min / target SDK | 28 / 35 |
| ABI | universal (no native libraries) |
| Skin viewer source | archived from LeviLauncher/Fold Craft Launcher tree in `app/old/source` |

## Dex layout

- `classes.dex` - the compiled KS UI (`com.ks.android.mcpe.launcher.*`,
  including the activities). The build injects this dex.
- `classes2.dex` - apktool output from `smali_classes2`: `com.mio.skin.*`,
  `com.tungsten.fclcore.util.skin.*`, and `kotlin.*`.
- Android only loads `classesN.dex` consecutively from `classes.dex`, so the
  build fills `classes.dex` when apktool produces only `classes2.dex`. Never
  leave a gap in the dex sequence.

## Launch behavior

`GameLauncher` is the app's own launch path and does **not** load, hook, or
host the game runtime. It resolves `com.mojang.minecraftpe` with
`PackageManager`, then uses `getLaunchIntentForPackage` (falling back to the
leanback intent and a `MAIN`/`LAUNCHER` activity query) and starts that
activity. Minecraft therefore runs in its own process. The manifest must keep
the `<queries><package android:name="com.mojang.minecraftpe" /></queries>`
entry so Android 11+ package visibility works.

`EngineLauncher` is kept only as an optional reflection bridge for the
archived feature pages:

```
VersionManager.get(Context)
  -> loadAllVersions()
  -> getSelectedVersion()
```

Those classes are not bundled, so `isAvailable()` returns `false` and only
the engine-backed home buttons (CONTENT, MODS, INSTANCES, SETTINGS) show
their existing error toasts. Skin import, emotes, and the 3D preview work
locally. Do not re-add the archived engine unless the user explicitly asks;
an in-app game runtime is a separate, much larger project.

## Verify a build

```bash
BT=/usr/local/lib/android/sdk/build-tools/37.0.0
APK=ks-mcpe-launcher/release/KS-MCPL-2.0.0.apk
$BT/aapt2 dump badging "$APK" | head -8
$BT/apksigner verify --print-certs "$APK"
$BT/zipalign -c -p 4 "$APK"
unzip -l "$APK" | grep -E 'classes[0-9]*\.dex|assets/img/alex\.png'
sha256sum -c "$APK.sha256"   # run from the release directory
```

Expected:

- Package `com.ks.android.mcpe.launcher`, versionName `2.0.0`, versionCode
  `20000`, launcher `com.ks.android.mcpe.launcher.LoadingActivity`.
- `classes.dex` contains `HomeActivity`, `LoadingActivity`,
  `LaunchingActivity`, and `GameLauncher`; `classes2.dex` contains
  `SkinViewer` and `NormalizedSkin`.
- No `lib/` directory is required.
- `resources.arsc` is `Stored` (uncompressed) and 4-byte aligned. A deflated
  `resources.arsc` makes Android reject the APK with
  `INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED` ("there was a problem
  parsing the package"). Keep `arsc` in `apktool.yml` `doNotCompress`; the
  build also checks it.
- `classes.dex` and `classes2.dex` are stored uncompressed and aligned.

Quick dex presence check:

```bash
unzip -p "$APK" classes.dex | strings | grep -q HomeActivity
unzip -p "$APK" classes2.dex | strings | grep -q SkinViewer
```

## Rules

- Do not commit build outputs, keystores, or `credentials.env`.
- Keep the KS Start UI (`app/source`) as the only built app. Do not merge
  the archived engine tree back in without an explicit task.
- Keep `app/old` intact as the reference for the previous hybrid.
- Keep the `ks_` resource prefix and the `Res` name resolution
  (`ks_` + layout/id/string/drawable name).
- Do not rename or delete the skin viewer smali packages or their Kotlin
  dependencies; the home layout inflates `com.mio.skin.SkinViewer` by name.
- Keep the signing key stable between releases. If the keystore fingerprint
  changes, users cannot update in place and must uninstall first.
- Do not create a CI workflow for this project unless the user asks. Builds
  are local.
- Device testing is separate: see the `apk-install-verify` skill. The new
  APK has no native libraries and installs on any ABI; the archived hybrid
  was arm64-v8a only.
