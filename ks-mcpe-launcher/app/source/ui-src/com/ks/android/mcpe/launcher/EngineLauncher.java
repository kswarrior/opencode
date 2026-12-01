package com.ks.android.mcpe.launcher;

import android.content.Context;

/**
 * Optional bridge to the archived LeviLauncher engine.
 *
 * <p>The KS start build does not include that engine, so feature pages that
 * depend on it stay unavailable. Minecraft launching is handled by
 * {@link GameLauncher} instead.
 */
final class EngineLauncher {

    private static final String TAG = "KsEngineLauncher";
    private static final String VERSION_MANAGER =
            "org.levimc.launcher.core.versions.VersionManager";
    private static final String MINECRAFT_LAUNCHER =
            "org.levimc.launcher.core.minecraft.MinecraftLauncher";

    private EngineLauncher() {
    }

    static boolean isAvailable() {
        try {
            Class.forName(MINECRAFT_LAUNCHER, false,
                    EngineLauncher.class.getClassLoader());
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    static boolean prepareVersionManager(Context context)
            throws ReflectiveOperationException {
        ClassLoader loader = EngineLauncher.class.getClassLoader();
        Class<?> managerClass = Class.forName(VERSION_MANAGER, true, loader);
        Object manager = managerClass
                .getMethod("get", Context.class)
                .invoke(null, context.getApplicationContext());
        managerClass.getMethod("loadAllVersions").invoke(manager);
        return managerClass.getMethod("getSelectedVersion").invoke(manager) != null;
    }
}
