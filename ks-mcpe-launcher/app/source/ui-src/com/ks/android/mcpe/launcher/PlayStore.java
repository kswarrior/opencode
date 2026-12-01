package com.ks.android.mcpe.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

/** Opens the official Minecraft listing in Google Play, with a browser fallback. */
final class PlayStore {

    private static final String TAG = "KsPlayStore";
    private static final String MARKET_URL =
            "market://details?id=" + MinecraftInstallation.PACKAGE;
    private static final String WEB_URL =
            "https://play.google.com/store/apps/details?id="
                    + MinecraftInstallation.PACKAGE;

    private PlayStore() {
    }

    static void open(Activity activity) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(MARKET_URL)));
            return;
        } catch (ActivityNotFoundException | RuntimeException ignored) {
            Log.w(TAG, "Google Play app is unavailable; using the browser listing");
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(WEB_URL)));
        } catch (ActivityNotFoundException | RuntimeException error) {
            Log.e(TAG, "No browser is available for the Play listing", error);
            Toast.makeText(activity, Res.string(activity, "play_store_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }
}
