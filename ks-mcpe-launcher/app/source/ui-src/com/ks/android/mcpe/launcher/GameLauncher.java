package com.ks.android.mcpe.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * Starts the installed Minecraft with a plain Android activity launch.
 *
 * <p>This intentionally does not load or host the game runtime: it uses the
 * game's own launcher activity and lets Android run it in Minecraft's process.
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

    static final String MINECRAFT_PACKAGE = "com.mojang.minecraftpe";

    private static final String TAG = "KsGameLauncher";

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
        String[] abis = android.os.Process.is64Bit()
                ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS;
        if (abis.length > 0) {
            return abis[0];
        }
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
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
            PackageManager manager = activity.getPackageManager();
            PackageInfo info;
            try {
                info = manager.getPackageInfo(MINECRAFT_PACKAGE, 0);
            } catch (PackageManager.NameNotFoundException notFound) {
                throw new IllegalStateException(
                        "Minecraft Bedrock Edition is not installed", notFound);
            }
            log(activity, listener, "launch_log_abi", runtimeAbi());
            log(activity, listener, "launch_log_selected",
                    versionName(info), Long.toString(info.getLongVersionCode()));

            step(listener, STEP_ENGINE);
            Intent intent = manager.getLaunchIntentForPackage(MINECRAFT_PACKAGE);
            if (intent == null) {
                intent = manager.getLeanbackLaunchIntentForPackage(MINECRAFT_PACKAGE);
            }
            if (intent == null) {
                intent = resolveLauncherIntent(manager);
            }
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

    private static Intent resolveLauncherIntent(PackageManager manager) {
        Intent query = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(MINECRAFT_PACKAGE);
        List<ResolveInfo> activities = manager.queryIntentActivities(query, 0);
        if (activities == null || activities.isEmpty()) {
            return null;
        }
        ResolveInfo best = activities.get(0);
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setClassName(best.activityInfo.packageName, best.activityInfo.name);
        return intent;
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
