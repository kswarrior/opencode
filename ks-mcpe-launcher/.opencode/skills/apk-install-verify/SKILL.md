---
name: apk-install-verify
description: Use when installing or testing the KS MCPL APK (com.ks.android.mcpe.launcher) on an Android emulator or device, reproducing "app not installed" reports, or interpreting INSTALL_FAILED_* errors for this project. Covers the UI-only 2.0.0 start screens, the archived 1.0.15 hybrid, dex layout, and logcat checks.
---

# APK install and device verification

Current package: `com.ks.android.mcpe.launcher`, new app version `2.0.0`
(versionCode `20000`). It is the UI-only KS Start build with no native
libraries, so it installs on any ABI.

The archived 1.0.15 hybrid under `app/old` used the same package and was
`arm64-v8a` only. Do not confuse its APKs (`KS-MCPE-Launcher-*` /
`KS-MCPL-1.0.*`) with the new `KS-MCPL-2.0.0.apk`.

## Pre-install checks

```bash
BT=/usr/local/lib/android/sdk/build-tools/37.0.0
APK=ks-mcpe-launcher/release/KS-MCPL-2.0.0.apk

$BT/aapt2 dump badging "$APK" | head -8
$BT/zipalign -c -p 4 "$APK"
$BT/apksigner verify --print-certs "$APK" | head -5
unzip -l "$APK" | grep -E 'classes[0-9]*\.dex|assets/img/alex\.png'
sha256sum -c "$APK.sha256"   # run from ks-mcpe-launcher/release
```

Expected: package `com.ks.android.mcpe.launcher`, versionCode `20000`,
versionName `2.0.0`, minSdk 28, targetSdk 35, launcher
`com.ks.android.mcpe.launcher.LoadingActivity`, dex files `classes.dex` (KS
UI) and `classes2.dex` (skin viewer/Kotlin), no `lib/` directory.

The signing certificate is whatever `release/signing/ks-mcpe.keystore`
contains; in this workspace it is SHA-256
`8993bf49b20176785b55cd0fa567d226d30b389b37c715f0d22765e4831b586c`,
the same key that signed the checked-in `release/*.apk` assets. Confirm with
`apksigner`/`keytool` before reporting an upgrade failure.

## Install test

```bash
ADB=/usr/local/lib/android/sdk/platform-tools/adb
$ADB devices
$ADB install -r ks-mcpe-launcher/release/KS-MCPL-2.0.0.apk
$ADB shell pm list packages | grep 'ks\.android\.mcpe'
```

If an older KS build is installed with a different signing key, the install
fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Uninstall the old package
first and warn that this may delete launcher data:

```bash
$ADB uninstall com.ks.android.mcpe.launcher
$ADB install ks-mcpe-launcher/release/KS-MCPL-2.0.0.apk
```

To test side-by-side with the original LeviLauncher, install
`org.levimc.launcher` first; the new manifest has no providers or signature
permissions, so collisions are not expected.

## Launch test

```bash
$ADB logcat -c
$ADB shell monkey -p com.ks.android.mcpe.launcher \
  -c android.intent.category.LAUNCHER 1
sleep 12
$ADB shell pidof com.ks.android.mcpe.launcher
$ADB shell dumpsys activity activities | grep -E 'mResumedActivity' | head -1
$ADB logcat -d | grep -E 'FATAL EXCEPTION|AndroidRuntime|KsHome|KsLaunchingActivity' | head -80
```

Expected flow:

1. `com.ks.android.mcpe.launcher/.LoadingActivity`
2. `com.ks.android.mcpe.launcher/.HomeActivity` after the progress animation
3. `com.ks.android.mcpe.launcher/.LaunchingActivity` when LAUNCH is tapped

A live PID and a resumed KS activity, with no `FATAL EXCEPTION`, means the
app boots. Watch `KsHome` for 3D-viewer reflection errors: the home page must
still render if the viewer fails, but a missing `com.mio.skin.*` class would
mean the copied dex is incomplete.

## Testing LAUNCH

`LaunchingActivity` checks for `com.mojang.minecraftpe`, then `GameLauncher`
starts the game's own launcher activity. Expected:

- Minecraft not installed -> missing-installation screen.
- Minecraft installed -> KS shows "MINECRAFT LAUNCHED" and Minecraft opens in
  its own process/task. This is a direct launch, not in-app hosting, so do not
  expect the KS UI (or the game) to appear embedded in one process.
- Minecraft installed but no launchable activity -> launch-failed screen.

Verify the foreground package changes to `com.mojang.minecraftpe`; the KS
process may remain alive behind it. CONTENT/MODS/INSTANCES/SETTINGS still
show error toasts because their engine activities are not bundled.

## Diagnosing install failures

| Error | Likely cause | Fix |
| --- | --- | --- |
| `INSTALL_FAILED_NO_MATCHING_ABIS` | Wrong APK; the archived hybrid is arm64-only | Install `KS-MCPL-2.0.0.apk` (universal) or use an arm64 device |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Old KS build signed with another key | Uninstall the old package first; warn about data loss |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | Lower versionCode than installed | Install a higher versionCode or uninstall |
| `INSTALL_FAILED_INVALID_APK` | Corrupt or misaligned APK | Rebuild; `zipalign -f -p 4`; re-sign |
| "There was a problem parsing the package" / `INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED` | `resources.arsc` was deflated | Keep `arsc` in `apktool.yml` `doNotCompress` and rebuild |
| `INSTALL_PARSE_FAILED_NO_CERTIFICATES` | Unsigned or broken signature | Re-sign with `apksigner` (v1+v2+v3) |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | No space | Free space; the new APK is under 1 MB |

## With the mobile-mcp server

When `mobile-mcp` is connected, use `mobile_list_available_devices`,
`mobile_install_app`, `mobile_launch_app`, `mobile_list_elements_on_screen`,
`mobile_get_device_logs`, and `mobile_list_crashes`.

If `mobile_list_available_devices` is empty, do not silently allocate a paid
remote device. Ask the user first. Releasing a remote device wipes its state.

## Cleanup

`adb emu kill` for local emulators. Remote devices should be released only
after the whole test task is finished.
