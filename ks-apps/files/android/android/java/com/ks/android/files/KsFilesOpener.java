package com.ks.android.files;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

/**
 * Launches system handlers for files (VIEW / package installer) and the share
 * sheet. Keeping this in Java lets Android resolve intents and expose the real
 * package installer on every OEM build.
 */
public final class KsFilesOpener {
    private static final String TAG = "KSFiles";
    private static final String MIME_APK = "application/vnd.android.package-archive";
    private static final String[] INSTALLER_PACKAGES = {
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.sec.android.app.packageinstaller",
        "com.miui.packageinstaller",
        "com.coloros.packageinstaller",
        "com.oplus.packageinstaller",
        "com.vivo.packageinstaller",
        "com.huawei.packageinstaller",
        "com.hihonor.packageinstaller"
    };

    private KsFilesOpener() {}

    public static String open(Context context, Uri uri, String mime, boolean chooser, String title) {
        Intent view = baseIntent(Intent.ACTION_VIEW, uri, mime);
        try {
            launch(context, view, chooser, title);
            return null;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "No VIEW activity for " + mime, e);
        } catch (SecurityException e) {
            Log.w(TAG, "SecurityException opening " + mime, e);
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed opening " + mime, e);
        }

        if (MIME_APK.equals(mime)) {
            Intent install = baseIntent(Intent.ACTION_INSTALL_PACKAGE, uri, mime);
            install.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            install.putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, context.getPackageName());
            try {
                launch(context, install, chooser, title);
                return null;
            } catch (RuntimeException e) {
                Log.w(TAG, "ACTION_INSTALL_PACKAGE failed", e);
            }

            // Some vendor ROMs only expose the installer to an explicit package.
            String[] actions = {Intent.ACTION_INSTALL_PACKAGE, Intent.ACTION_VIEW};
            for (String pkg : INSTALLER_PACKAGES) {
                for (String action : actions) {
                    Intent explicit = baseIntent(action, uri, mime);
                    explicit.setPackage(pkg);
                    try {
                        launch(context, explicit, chooser, title);
                        return null;
                    } catch (RuntimeException e) {
                        Log.d(TAG, "Installer package " + pkg + " failed for " + action, e);
                    }
                }
            }
            return "Couldn't launch the package installer";
        }
        return "No app found to open this file";
    }

    public static String share(Context context, Uri uri, String mime, String title) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri("KS Files", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent chooser = Intent.createChooser(send, title);
        chooser.setClipData(ClipData.newRawUri("KS Files", uri));
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(chooser);
            return null;
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed sharing " + mime, e);
            return "No app found to share with";
        }
    }

    /** Copies plain text to the system clipboard. */
    public static String copyText(Context context, String text) {
        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) {
                return "Clipboard unavailable";
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("KS Files", text));
            return null;
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed to copy text", e);
            return "Couldn't copy to clipboard";
        }
    }

    /** Opens a Minecraft Bedrock package (.mcpack/.mcaddon/.mcworld/...) in Minecraft. */
    public static String openInMinecraft(Context context, Uri uri, String mime) {
        Intent intent = baseIntent(Intent.ACTION_VIEW, uri, mime);
        intent.setPackage("com.mojang.minecraftpe");
        try {
            context.startActivity(intent);
            return null;
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "Minecraft is not installed or cannot handle this file", e);
            return "Minecraft isn't installed or can't open this file";
        } catch (SecurityException e) {
            Log.w(TAG, "SecurityException opening in Minecraft", e);
            return "Couldn't open in Minecraft";
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed opening in Minecraft", e);
            return "Couldn't open in Minecraft";
        }
    }

    /** Opens a video in the built-in KS Files player activity. */
    public static String openVideo(Context context, Uri uri, String mime) {
        try {
            Intent intent = new Intent(context, KsFilesVideoActivity.class);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return null;
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed opening built-in video player", e);
            return "Couldn't open the video player";
        }
    }

    private static Intent baseIntent(String action, Uri uri, String mime) {
        Intent intent = new Intent(action);
        intent.setDataAndType(uri, mime);
        intent.addCategory(Intent.CATEGORY_DEFAULT);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("KS Files", uri));
        return intent;
    }

    private static void launch(Context context, Intent intent, boolean chooser, String title) {
        Intent target = intent;
        if (chooser) {
            target = Intent.createChooser(intent, title);
            target.setClipData(intent.getClipData());
            target.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(target);
    }
}
