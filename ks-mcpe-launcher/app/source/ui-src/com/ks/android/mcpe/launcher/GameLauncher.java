package com.ks.android.mcpe.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Starts the installed Minecraft with a plain Android activity launch.
 *
 * <p>This intentionally does not load or host the game runtime: it verifies the
 * Google Play installation, then uses the game's own launcher activity and lets
 * Android run it in Minecraft's process.
 */
final class GameLauncher {

    interface Callback {
        void onStarted();

        void onFailed(Throwable error);
    }

    interface StepListener {
        void onStep(int step);

        void onLog(String message);
    }

    static final int STEP_CHECK = 1;
    static final int STEP_ENGINE = 2;
    static final int STEP_PREPARE = 3;
    static final int STEP_START = 4;
    static final int TOTAL_STEPS = 4;
    static final String ENGINE_LABEL = "Direct launch";

    static final String MINECRAFT_PACKAGE = MinecraftInstallation.PACKAGE;

    private static final String TAG = "KsGameLauncher";

    static final class LaunchBlockedException extends IllegalStateException {
        final MinecraftInstallation installation;

        LaunchBlockedException(MinecraftInstallation installation) {
            super(blockedMessage(installation));
            this.installation = installation;
        }
    }

    private GameLauncher() {
    }

    static boolean isInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(MINECRAFT_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException notFound) {
            return false;
        }
    }

    static String runtimeAbi() {
        return MinecraftInstallation.deviceAbi();
    }

    static void launch(Activity activity, Callback callback, StepListener listener) {
        new Thread(() -> launchBlocking(activity, callback, listener),
                "ks-mcpe-launch").start();
    }

    private static void launchBlocking(Activity activity, Callback callback,
                                       StepListener listener) {
        long startedAt = SystemClock.elapsedRealtime();
        try {
            log(activity, listener, "launch_log_engine_loading");

            step(listener, STEP_CHECK);
            MinecraftInstallation installation =
                    MinecraftInstallation.inspect(activity);
            if (!installation.installed) {
                throw new LaunchBlockedException(installation);
            }
            log(activity, listener, "launch_log_abi", installation.abi);
            log(activity, listener, "launch_log_selected",
                    installation.versionName,
                    Long.toString(installation.versionCode));
            log(activity, listener, "launch_log_installer",
                    installation.installer == null
                            ? "unknown" : installation.installer);
            log(activity, listener, "launch_log_cert",
                    MinecraftInstallation.shortDigest(
                            installation.primaryDigest));
            if (installation.trust != MinecraftInstallation.Trust.VERIFIED_PLAY) {
                throw new LaunchBlockedException(installation);
            }
            if (!installation.launchable) {
                throw new LaunchBlockedException(installation);
            }
            logVerified(activity, listener, installation.pinMode);

            step(listener, STEP_ENGINE);
            PackageManager manager = activity.getPackageManager();
            Intent intent = MinecraftInstallation.resolveLaunchIntent(manager);
            if (intent == null) {
                throw new IllegalStateException(
                        "Minecraft is installed but has no launchable activity");
            }

            step(listener, STEP_PREPARE);
            log(activity, listener, "launch_log_invoking");
            final Intent launchIntent = intent;
            activity.runOnUiThread(() -> {
                try {
                    activity.startActivity(launchIntent);
                    callback.onStarted();
                } catch (ActivityNotFoundException notFound) {
                    callback.onFailed(new IllegalStateException(
                            "Minecraft launch activity was not found", notFound));
                } catch (Throwable error) {
                    callback.onFailed(error);
                }
            });
            log(activity, listener, "launch_log_complete",
                    Long.valueOf(SystemClock.elapsedRealtime() - startedAt));
        } catch (Throwable error) {
            Log.e(TAG, "Minecraft launch failed", error);
            activity.runOnUiThread(() -> callback.onFailed(error));
        }
    }

    private static void logVerified(Activity activity, StepListener listener,
                                    MinecraftInstallation.PinMode pinMode) {
        switch (pinMode) {
            case BUILD_PIN:
                log(activity, listener, "launch_log_verified_pin");
                break;
            case RECORDED:
                log(activity, listener, "launch_log_verified_recorded");
                break;
            case CONTINUITY:
                log(activity, listener, "launch_log_verified_continuity");
                break;
            default:
                log(activity, listener, "launch_log_verified_play");
                break;
        }
    }

    private static String blockedMessage(MinecraftInstallation installation) {
        switch (installation.trust) {
            case NOT_INSTALLED:
                return "Minecraft Bedrock Edition is not installed";
            case UNVERIFIED_SOURCE:
                return "Minecraft was not installed by Google Play";
            case CERT_MISMATCH:
                return "Minecraft signing certificate does not match the Play record";
            case CERT_UNAVAILABLE:
                return "Android did not expose the Minecraft signing certificate";
            case ERROR:
                return "Minecraft installation could not be inspected";
            case VERIFIED_PLAY:
                if (!installation.launchable) {
                    return "Minecraft is installed but has no launchable activity";
                }
                return "Minecraft launch was blocked";
            default:
                return "Minecraft launch was blocked";
        }
    }

    private static String versionName(PackageInfo info) {
        return info.versionName == null || info.versionName.isEmpty()
                ? "unknown" : info.versionName;
    }

    private static void step(StepListener listener, int step) {
        if (listener != null) {
            listener.onStep(step);
        }
    }

    private static void log(Activity activity, StepListener listener,
                            String name, Object... args) {
        if (listener == null) {
            return;
        }
        try {
            listener.onLog(activity.getString(Res.string(activity, name), args));
        } catch (Throwable error) {
            Log.w(TAG, "Unable to format log line " + name, error);
        }
    }
}
