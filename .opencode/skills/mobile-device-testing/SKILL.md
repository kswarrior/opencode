# Skill: mobile-device-testing

# Mobile Device Testing for KS MCPE Launcher

Adapted from [observer-spec/MobileDevice](https://github.com/observer-spec/MobileDevice) — GitHub Actions Android emulator testing.

## Overview

Run KS MCPE Launcher APK on a cloud-hosted Android API 35 emulator in GitHub Actions with live access via:
- **Browser VNC** — noVNC in browser (works everywhere)
- **scrcpy over Tailscale** — low-latency native streaming (requires Tailscale)

## Quick Start: Test Your APK Live

### 1. Trigger Manual Workflow Run
```bash
gh workflow run mobile-device-test.yml --repo kswarrior/opencode
```
Or: GitHub UI → Actions → "Mobile device test" → "Run workflow"

### 2. Access the Emulator
- **Browser**: Open workflow run → Summary → "Android emulator browser session" → login with `VNC_PASSWORD` secret
- **scrcpy (lower latency)**:
  ```bash
  # Get endpoint from CURRENT_SCRCPY_ENDPOINT.md in workflow artifacts
  adb connect <tailscale-ip>:5556
  scrcpy -s <tailscale-ip>:5556
  ```

### 3. Install & Test KS MCPL
```bash
# Inside the emulator (via adb shell or adb commands)
adb install /path/to/KS-MPL-1.0.10.apk
adb shell am start -n com.ks.android.mcpe.launcher/.HomeActivity
adb logcat | grep -i "ModNativeLoader\|ResourcePacksAdapter\|KS"
```

## GitHub Actions Workflow

Create `.github/workflows/mobile-device-test.yml`:

```yaml
name: Mobile device test
on:
  workflow_dispatch:  # manual only

jobs:
  android:
    runs-on: ubuntu-latest
    timeout-minutes: 30
    steps:
      - uses: actions/checkout@v4
      
      - name: Start Android emulator
        uses: reactivecircus/android-emulator-runner@v2
        with:
          api-level: 35
          arch: arm64
          force-avd-creation: true
          emulator-options: -no-window -gpu swiftshader_indirect -no-snapshot -no-audio -no-boot-anim
          script: |
            # Wait for boot
            adb wait-for-device shell 'while [[ -z $(getprop sys.boot_completed) ]]; do sleep 1; done'
            
            # Install KS MCPE Launcher
            adb install -r ks-mcpe-launcher/release/KS-MPL-1.0.10.apk
            
            # Launch app
            adb shell am start -n com.ks.android.mcpe.launcher/.HomeActivity
            
            # Keep alive for manual testing
            sleep 1800

      - name: Upload scrcpy endpoint (if Tailscale configured)
        if: env.TAILSCALE_AUTHKEY != ''
        run: |
          # Tailscale + scrcpy setup from observer-spec/MobileDevice
          curl -fsSL https://tailscale.com/install.sh | sh
          sudo tailscale up --authkey=${{ secrets.TAILSCALE_AUTHKEY }} --advertise-exit-node
          # scrcpy tunnel logic here...
```

## Secrets Required

| Secret | Purpose |
|--------|---------|
| `VNC_PASSWORD` | Browser VNC login password |
| `TAILSCALE_AUTHKEY` | (Optional) Ephemeral Tailscale key for scrcpy |

## Local Testing Alternative

If you want local Android emulator testing without GitHub Actions:

```bash
# Start emulator locally
emulator -avd test_arm64 -no-window -gpu swiftshader_indirect

# Install APK
adb install ks-mcpe-launcher/release/KS-MPL-1.0.10.apk

# Run with logging
adb shell am start -n com.ks.android.mcpe.launcher/.HomeActivity
adb logcat -s ModNativeLoader:V ModManager:V ResourcePacksAdapter:V *:S
```

## Debugging KS MCPL Issues

### Mods not loading (1 sec vs 5+ sec)
```bash
adb logcat | grep -i "ModNativeLoader\|ModManager\|Entry not found"
```
Check: `/sdcard/levimc/minecraft/<version>/mods/` has `.so` files with `manifest.json` containing `"entry": "mod.so"`

### Resource pack crash
```bash
adb logcat | grep -i "ResourcePacksAdapter\|Glide\|NullPointerException\|OutOfMemory"
```
Likely: icon loading race or missing icon file after import

## References
- Original: https://github.com/observer-spec/MobileDevice
- Android emulator runner: https://github.com/ReactiveCircus/android-emulator-runner
- scrcpy: https://github.com/Genymobile/scrcpy
- Tailscale GitHub Actions: https://github.com/tailscale/github-action