package com.ks.android.mcpe.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.util.Log;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Read-only inspection of the installed Minecraft package.
 *
 * <p>The Java check requires a Google Play install source and compares the
 * package's signing certificate with either an optional build-time pin or the
 * certificate recorded from the first Play install. It never loads or modifies
 * the game package.
 */
final class MinecraftInstallation {

    static final String PACKAGE = "com.mojang.minecraftpe";
    static final String PLAY_PACKAGE = "com.android.vending";

    private static final String TAG = "KsMcInstall";
    private static final String PREFS = "ks_mc_verification";
    private static final String KEY_PINS = "cert_pins";
    private static final String PIN_ARRAY = "ks_mc_cert_pins";

    enum Trust {
        NOT_INSTALLED,
        VERIFIED_PLAY,
        UNVERIFIED_SOURCE,
        CERT_MISMATCH,
        CERT_UNAVAILABLE,
        ERROR
    }

    enum PinMode {
        NONE,
        BUILD_PIN,
        RECORDED,
        CONTINUITY
    }

    final Trust trust;
    final PinMode pinMode;
    final boolean installed;
    final boolean launchable;
    final boolean playInstalled;
    final String versionName;
    final long versionCode;
    final String abi;
    final String deviceAbi;
    final String installer;
    final List<String> certificateDigests;
    final String primaryDigest;
    final String error;

    private MinecraftInstallation(Trust trust, PinMode pinMode, boolean installed,
                                  boolean launchable, boolean playInstalled,
                                  String versionName, long versionCode, String abi,
                                  String deviceAbi, String installer,
                                  List<String> certificateDigests, String error) {
        this.trust = trust;
        this.pinMode = pinMode;
        this.installed = installed;
        this.launchable = launchable;
        this.playInstalled = playInstalled;
        this.versionName = versionName;
        this.versionCode = versionCode;
        this.abi = abi;
        this.deviceAbi = deviceAbi;
        this.installer = installer;
        this.certificateDigests = certificateDigests;
        this.primaryDigest = certificateDigests.isEmpty()
                ? "" : certificateDigests.get(0);
        this.error = error;
    }

    static MinecraftInstallation inspect(Context context) {
        Context app = context.getApplicationContext();
        String deviceAbi = runtimeAbi();
        PackageManager manager = app.getPackageManager();
        PackageInfo info;
        try {
            info = manager.getPackageInfo(
                    PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException notFound) {
            return new MinecraftInstallation(Trust.NOT_INSTALLED, PinMode.NONE,
                    false, false, false, "", 0L, "", deviceAbi, null,
                    Collections.<String>emptyList(), null);
        } catch (Throwable error) {
            Log.e(TAG, "Could not inspect Minecraft", error);
            return errorResult(deviceAbi, error);
        }

        String versionName = info.versionName == null || info.versionName.isEmpty()
                ? "unknown" : info.versionName;
        String abi = gameAbi(info, deviceAbi);
        String installer = readInstaller(manager);
        boolean playInstalled = PLAY_PACKAGE.equals(installer);
        boolean launchable = resolveLaunchIntent(manager) != null;

        List<String> digests;
        try {
            digests = certificateDigests(info);
        } catch (Throwable error) {
            Log.e(TAG, "Could not read Minecraft signature", error);
            return new MinecraftInstallation(Trust.CERT_UNAVAILABLE, PinMode.NONE,
                    true, launchable, playInstalled, versionName,
                    info.getLongVersionCode(), abi, deviceAbi, installer,
                    Collections.<String>emptyList(), error.toString());
        }

        if (!playInstalled) {
            return new MinecraftInstallation(Trust.UNVERIFIED_SOURCE, PinMode.NONE,
                    true, launchable, false, versionName,
                    info.getLongVersionCode(), abi, deviceAbi, installer,
                    digests, null);
        }
        if (digests.isEmpty()) {
            return new MinecraftInstallation(Trust.CERT_UNAVAILABLE, PinMode.NONE,
                    true, launchable, true, versionName,
                    info.getLongVersionCode(), abi, deviceAbi, installer,
                    digests, null);
        }

        List<String> buildPins = readBuildPins(app);
        if (!buildPins.isEmpty()) {
            if (intersects(buildPins, digests)) {
                return verified(info, launchable, abi, deviceAbi, installer,
                        digests, PinMode.BUILD_PIN);
            }
            return new MinecraftInstallation(Trust.CERT_MISMATCH, PinMode.BUILD_PIN,
                    true, launchable, true, versionName,
                    info.getLongVersionCode(), abi, deviceAbi, installer,
                    digests, null);
        }

        SharedPreferences preferences = app.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        Set<String> stored = normalizedSet(
                preferences.getStringSet(KEY_PINS, Collections.<String>emptySet()));
        if (stored.isEmpty()) {
            LinkedHashSet<String> pins = new LinkedHashSet<>(digests);
            preferences.edit().putStringSet(KEY_PINS, pins).commit();
            return verified(info, launchable, abi, deviceAbi, installer,
                    digests, PinMode.RECORDED);
        }
        if (!intersects(stored, digests)) {
            return new MinecraftInstallation(Trust.CERT_MISMATCH, PinMode.CONTINUITY,
                    true, launchable, true, versionName,
                    info.getLongVersionCode(), abi, deviceAbi, installer,
                    digests, null);
        }
        LinkedHashSet<String> updated = new LinkedHashSet<>(stored);
        updated.addAll(digests);
        if (!updated.equals(stored)) {
            preferences.edit().putStringSet(KEY_PINS, updated).commit();
        }
        return verified(info, launchable, abi, deviceAbi, installer,
                digests, PinMode.CONTINUITY);
    }

    private static MinecraftInstallation verified(PackageInfo info,
                                                  boolean launchable, String abi,
                                                  String deviceAbi, String installer,
                                                  List<String> digests,
                                                  PinMode pinMode) {
        return new MinecraftInstallation(Trust.VERIFIED_PLAY, pinMode, true,
                launchable, true,
                info.versionName == null ? "unknown" : info.versionName,
                info.getLongVersionCode(), abi, deviceAbi, installer,
                digests, null);
    }

    static Intent resolveLaunchIntent(PackageManager manager) {
        Intent intent = manager.getLaunchIntentForPackage(PACKAGE);
        if (intent != null) {
            return intent;
        }
        intent = manager.getLeanbackLaunchIntentForPackage(PACKAGE);
        if (intent != null) {
            return intent;
        }
        Intent query = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(PACKAGE);
        List<ResolveInfo> activities = manager.queryIntentActivities(query, 0);
        if (activities == null || activities.isEmpty()) {
            return null;
        }
        ResolveInfo best = activities.get(0);
        Intent resolved = new Intent(Intent.ACTION_MAIN);
        resolved.addCategory(Intent.CATEGORY_LAUNCHER);
        resolved.setClassName(best.activityInfo.packageName, best.activityInfo.name);
        return resolved;
    }

    private static MinecraftInstallation errorResult(String deviceAbi,
                                                     Throwable error) {
        return new MinecraftInstallation(Trust.ERROR, PinMode.NONE, false,
                false, false, "", 0L, "", deviceAbi, null,
                Collections.<String>emptyList(), error.toString());
    }

    private static String gameAbi(PackageInfo info, String fallback) {
        ApplicationInfo application = info.applicationInfo;
        if (application != null) {
            String nativeDir = application.nativeLibraryDir;
            if (nativeDir != null) {
                int marker = nativeDir.lastIndexOf("/lib/");
                if (marker >= 0 && marker + 5 < nativeDir.length()) {
                    String abi = nativeDir.substring(marker + 5);
                    switch (abi) {
                        case "arm64":
                            return "arm64-v8a";
                        case "arm":
                            return "armeabi-v7a";
                        case "x86":
                        case "x86_64":
                            return abi;
                        default:
                            if (!abi.isEmpty()) {
                                return abi;
                            }
                            break;
                    }
                }
            }
        }
        return fallback;
    }

    private static String readInstaller(PackageManager manager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                InstallSourceInfo source = manager.getInstallSourceInfo(PACKAGE);
                String installer = source.getInstallingPackageName();
                if (installer == null || installer.isEmpty()) {
                    installer = source.getInitiatingPackageName();
                }
                if (installer == null || installer.isEmpty()) {
                    installer = source.getOriginatingPackageName();
                }
                return installer;
            }
            return manager.getInstallerPackageName(PACKAGE);
        } catch (Throwable error) {
            Log.w(TAG, "Could not read Minecraft install source", error);
            return null;
        }
    }

    private static List<String> certificateDigests(PackageInfo info)
            throws Exception {
        SigningInfo signing = info.signingInfo;
        if (signing == null) {
            return Collections.emptyList();
        }
        Signature[] signatures;
        if (signing.hasMultipleSigners()) {
            signatures = signing.getApkContentsSigners();
        } else {
            signatures = signing.getSigningCertificateHistory();
            if (signatures == null || signatures.length == 0) {
                signatures = signing.getApkContentsSigners();
            }
        }
        if (signatures == null || signatures.length == 0) {
            return Collections.emptyList();
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Signature signature : signatures) {
            byte[] hash = digest.digest(signature.toByteArray());
            result.add(toHex(hash));
        }
        return Collections.unmodifiableList(new ArrayList<>(result));
    }

    private static List<String> readBuildPins(Context context) {
        try {
            int id = context.getResources().getIdentifier(
                    PIN_ARRAY, "array", context.getPackageName());
            if (id == 0) {
                return Collections.emptyList();
            }
            String[] values = context.getResources().getStringArray(id);
            List<String> pins = new ArrayList<>();
            for (String value : values) {
                String normalized = normalizeDigest(value);
                if (normalized != null && !pins.contains(normalized)) {
                    pins.add(normalized);
                }
            }
            return pins;
        } catch (Throwable error) {
            Log.w(TAG, "Could not read build certificate pins", error);
            return Collections.emptyList();
        }
    }

    private static Set<String> normalizedSet(Set<String> values) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values == null) {
            return result;
        }
        for (String value : values) {
            String normalized = normalizeDigest(value);
            if (normalized != null) {
                result.add(normalized);
            }
        }
        return result;
    }

    private static boolean intersects(List<String> pins, List<String> digests) {
        for (String digest : digests) {
            if (pins.contains(digest)) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersects(Set<String> pins, List<String> digests) {
        for (String digest : digests) {
            if (pins.contains(digest)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeDigest(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.replaceAll("[^0-9a-fA-F]", "")
                .toLowerCase(Locale.US);
        return normalized.length() == 64 ? normalized : null;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xf, 16));
            builder.append(Character.forDigit(value & 0xf, 16));
        }
        return builder.toString();
    }

    static String shortDigest(String digest) {
        if (digest == null || digest.isEmpty()) {
            return "unavailable";
        }
        return digest.length() <= 16 ? digest : digest.substring(0, 16) + "…";
    }

    static String deviceAbi() {
        return runtimeAbi();
    }

    private static String runtimeAbi() {
        String[] abis = android.os.Process.is64Bit()
                ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS;
        if (abis.length > 0) {
            return abis[0];
        }
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
    }
}
