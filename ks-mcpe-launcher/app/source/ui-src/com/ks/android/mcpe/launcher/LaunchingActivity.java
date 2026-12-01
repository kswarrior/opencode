package com.ks.android.mcpe.launcher;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class LaunchingActivity extends BaseActivity {

    private static final String TAG = "KsLaunchingActivity";
    private static final String MINECRAFT_PACKAGE = "com.mojang.minecraftpe";
    private static final long CHECK_DELAY_MS = 300L;
    private static final long START_DELAY_MS = 250L;
    private static final int MAX_LOG_LINES = 64;

    private enum FailureAction {
        FINISH,
        OPEN_PLAY,
        OPEN_DETAILS
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final List<String> logLines = new ArrayList<>();

    private ImageView logo;
    private TextView titleView;
    private TextView statusView;
    private TextView detailView;
    private ProgressBar progressView;
    private TextView actionView;
    private TextView stepView;
    private TextView logView;
    private ScrollView logScroll;
    private long startedAt;
    private boolean launchStarted;
    private boolean checking;
    private FailureAction failureAction = FailureAction.FINISH;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(Res.layout(this, "activity_launching"));

        logo = findViewById(Res.view(this, "launching_logo"));
        titleView = findViewById(Res.view(this, "launching_title"));
        statusView = findViewById(Res.view(this, "launching_status"));
        detailView = findViewById(Res.view(this, "launching_detail"));
        progressView = findViewById(Res.view(this, "launching_progress"));
        actionView = findViewById(Res.view(this, "launching_action"));
        stepView = findViewById(Res.view(this, "launching_step"));
        logView = findViewById(Res.view(this, "launching_log"));
        logScroll = findViewById(Res.view(this, "launching_log_scroll"));
        TextView versionView = findViewById(Res.view(this, "launching_version"));

        startedAt = SystemClock.elapsedRealtime();
        versionView.setText(getString(Res.string(this, "version_format"), appVersionName()));
        actionView.setOnClickListener(view -> handleAction());

        fillInfo();
        setStep(GameLauncher.STEP_CHECK);
        appendLog(Res.string(this, "launch_log_launcher"),
                appVersionName(), Long.valueOf(appVersionCode()));
        appendLog(Res.string(this, "launch_log_device"),
                deviceName(), Build.VERSION.RELEASE,
                Integer.valueOf(Build.VERSION.SDK_INT), GameLauncher.runtimeAbi());
        PackageInfo minecraft = minecraftPackage();
        if (minecraft != null) {
            appendLog(Res.string(this, "launch_log_mc_version"),
                    minecraftVersionName(minecraft),
                    Long.valueOf(minecraft.getLongVersionCode()));
        }
        appendLog(Res.string(this, "launch_log_engine_label"), GameLauncher.ENGINE_LABEL);
        appendLog(Res.string(this, "launch_log_checking"));

        handler.postDelayed(this::checkInstallation, CHECK_DELAY_MS);
    }

    private void fillInfo() {
        TextView minecraftView = findViewById(Res.view(this, "launching_info_minecraft"));
        TextView engineView = findViewById(Res.view(this, "launching_info_engine"));
        TextView deviceView = findViewById(Res.view(this, "launching_info_device"));
        TextView systemView = findViewById(Res.view(this, "launching_info_system"));

        PackageInfo minecraft = minecraftPackage();
        if (minecraft == null) {
            minecraftView.setText(Res.string(this, "info_not_installed"));
        } else {
            minecraftView.setText(getString(Res.string(this, "info_build"),
                    minecraftVersionName(minecraft),
                    Long.valueOf(minecraft.getLongVersionCode())));
        }
        engineView.setText(GameLauncher.ENGINE_LABEL);
        deviceView.setText(deviceName());
        systemView.setText(getString(Res.string(this, "info_system_value"),
                Build.VERSION.RELEASE, Integer.valueOf(Build.VERSION.SDK_INT),
                GameLauncher.runtimeAbi()));
    }

    private void checkInstallation() {
        if (isFinishing() || checking) {
            return;
        }
        checking = true;
        statusView.setText(Res.string(this, "launching_checking"));
        detailView.setText(Res.string(this, "launching_detail"));
        new Thread(() -> {
            MinecraftInstallation installation =
                    MinecraftInstallation.inspect(this);
            runOnUiThread(() -> {
                checking = false;
                if (!isFinishing() && !isDestroyed()) {
                    onInspection(installation);
                }
            });
        }, "ks-mcpe-verify").start();
    }

    private void onInspection(MinecraftInstallation installation) {
        updateInfo(installation);
        appendLog(Res.string(this, "launch_log_installer"),
                installation.installer == null
                        ? getString(Res.string(this, "value_unknown"))
                        : installation.installer);
        appendLog(Res.string(this, "launch_log_cert"),
                MinecraftInstallation.shortDigest(installation.primaryDigest));

        if (!installation.installed) {
            appendLog(Res.string(this, "launch_log_missing"));
            showFailure(Res.string(this, "missing_title"),
                    getString(Res.string(this, "missing_detail")),
                    FailureAction.OPEN_PLAY);
            return;
        }
        if (installation.trust != MinecraftInstallation.Trust.VERIFIED_PLAY) {
            showBlocked(installation);
            return;
        }
        if (!installation.launchable) {
            appendLog(Res.string(this, "launch_log_no_activity"));
            showFailure(Res.string(this, "launch_failed_title"),
                    getString(Res.string(this, "launch_no_activity")),
                    FailureAction.OPEN_DETAILS);
            return;
        }

        logVerified(installation.pinMode);
        appendLog(Res.string(this, "launch_log_installed"));
        appendLog(Res.string(this, "launch_log_engine_ready"));
        statusView.setText(Res.string(this, "launching_starting"));
        detailView.setText(Res.string(this, "launching_starting"));
        appendLog(Res.string(this, "launch_log_starting"));
        handler.postDelayed(this::startMinecraft, START_DELAY_MS);
    }

    private void updateInfo(MinecraftInstallation installation) {
        TextView minecraftView = findViewById(Res.view(this, "launching_info_minecraft"));
        TextView engineView = findViewById(Res.view(this, "launching_info_engine"));
        if (installation.installed) {
            minecraftView.setText(getString(Res.string(this, "info_build"),
                    installation.versionName,
                    Long.valueOf(installation.versionCode)));
        } else {
            minecraftView.setText(Res.string(this, "info_not_installed"));
        }
        boolean ready = installation.trust == MinecraftInstallation.Trust.VERIFIED_PLAY
                && installation.launchable;
        engineView.setText(Res.string(this,
                ready ? "launch_info_verified" : "launch_info_blocked"));
    }

    private void showBlocked(MinecraftInstallation installation) {
        int detailRes;
        FailureAction action = FailureAction.OPEN_PLAY;
        switch (installation.trust) {
            case UNVERIFIED_SOURCE:
                appendLog(Res.string(this, "launch_log_unverified"));
                detailRes = Res.string(this, "launch_blocked_source");
                break;
            case CERT_MISMATCH:
                appendLog(Res.string(this, "launch_log_mismatch"));
                detailRes = Res.string(this, "launch_blocked_cert");
                break;
            case CERT_UNAVAILABLE:
                appendLog(Res.string(this, "launch_log_cert_unavailable"));
                detailRes = Res.string(this, "launch_blocked_cert_missing");
                break;
            case ERROR:
            default:
                detailRes = Res.string(this, "launch_failed_detail");
                action = FailureAction.OPEN_DETAILS;
                break;
        }
        showFailure(Res.string(this, "launch_blocked_title"),
                getString(detailRes), action);
    }

    private void logVerified(MinecraftInstallation.PinMode pinMode) {
        switch (pinMode) {
            case BUILD_PIN:
                appendLog(Res.string(this, "launch_log_verified_pin"));
                break;
            case RECORDED:
                appendLog(Res.string(this, "launch_log_verified_recorded"));
                break;
            case CONTINUITY:
                appendLog(Res.string(this, "launch_log_verified_continuity"));
                break;
            default:
                appendLog(Res.string(this, "launch_log_verified_play"));
                break;
        }
    }

    private PackageInfo minecraftPackage() {
        try {
            return getPackageManager().getPackageInfo(
                    GameLauncher.MINECRAFT_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException notFound) {
            return null;
        }
    }

    private void startMinecraft() {
        if (isFinishing() || launchStarted) {
            return;
        }
        launchStarted = true;
        GameLauncher.launch(this, new GameLauncher.Callback() {
            @Override
            public void onStarted() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                appendLog(Res.string(LaunchingActivity.this, "launch_log_started"));
                appendLog(Res.string(LaunchingActivity.this, "launch_log_sequence"),
                        Long.valueOf(SystemClock.elapsedRealtime() - startedAt));
                showLaunched();
            }

            @Override
            public void onFailed(Throwable error) {
                Log.e(TAG, "Launch failed", error);
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (error instanceof GameLauncher.LaunchBlockedException) {
                    MinecraftInstallation installation =
                            ((GameLauncher.LaunchBlockedException) error).installation;
                    updateInfo(installation);
                    if (!installation.installed) {
                        appendLog(Res.string(LaunchingActivity.this,
                                "launch_log_missing"));
                        showFailure(Res.string(LaunchingActivity.this,
                                        "missing_title"),
                                getString(Res.string(LaunchingActivity.this,
                                        "missing_detail")),
                                FailureAction.OPEN_PLAY);
                    } else if (installation.trust
                            == MinecraftInstallation.Trust.VERIFIED_PLAY
                            && !installation.launchable) {
                        appendLog(Res.string(LaunchingActivity.this,
                                "launch_log_no_activity"));
                        showFailure(Res.string(LaunchingActivity.this,
                                        "launch_failed_title"),
                                getString(Res.string(LaunchingActivity.this,
                                        "launch_no_activity")),
                                FailureAction.OPEN_DETAILS);
                    } else {
                        showBlocked(installation);
                    }
                    launchStarted = false;
                    return;
                }
                String reason = describeError(error);
                appendLog(Res.string(LaunchingActivity.this, "launch_log_failed"), reason);
                if (!isFinishing()) {
                    showFailure(Res.string(LaunchingActivity.this, "launch_failed_title"),
                            getString(Res.string(LaunchingActivity.this,
                                    "launch_failed_reason"), reason));
                    launchStarted = false;
                }
            }
        }, new GameLauncher.StepListener() {
            @Override
            public void onStep(int step) {
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        setStep(step);
                    }
                });
            }

            @Override
            public void onLog(String message) {
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        appendLog(message);
                    }
                });
            }
        });
    }

    private void setStep(int step) {
        if (stepView != null) {
            stepView.setText(getString(Res.string(this, "launch_step"),
                    Integer.valueOf(step), Integer.valueOf(GameLauncher.TOTAL_STEPS)));
        }
    }

    private void appendLog(int messageRes, Object... args) {
        appendLog(getString(messageRes, args));
    }

    private void appendLog(String message) {
        String line = "[" + timeFormat.format(new Date()) + "] " + message;
        logLines.add(line);
        while (logLines.size() > MAX_LOG_LINES) {
            logLines.remove(0);
        }
        if (logView == null) {
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < logLines.size(); i++) {
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(logLines.get(i));
        }
        logView.setText(builder.toString());
        final ScrollView scroll = logScroll;
        if (scroll != null) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void showLaunched() {
        setStep(GameLauncher.STEP_START);
        failureAction = FailureAction.FINISH;
        actionView.setText(Res.string(this, "back_to_home"));
        titleView.setText(Res.string(this, "launched_title"));
        statusView.setText(Res.string(this, "launching_starting"));
        detailView.setText(Res.string(this, "launched_detail"));
        progressView.setVisibility(View.GONE);
        actionView.setVisibility(View.VISIBLE);
        logo.setAlpha(1f);
    }

    private void showFailure(int titleRes, CharSequence detail) {
        showFailure(titleRes, detail, FailureAction.FINISH);
    }

    private void showFailure(int titleRes, CharSequence detail,
                             FailureAction action) {
        failureAction = action;
        titleView.setText(titleRes);
        statusView.setText(titleRes);
        detailView.setText(detail);
        actionView.setText(actionText(action));
        progressView.setVisibility(View.GONE);
        actionView.setVisibility(View.VISIBLE);
        logo.setAlpha(0.4f);
    }

    private int actionText(FailureAction action) {
        switch (action) {
            case OPEN_PLAY:
                return Res.string(this, "open_play_store");
            case OPEN_DETAILS:
                return Res.string(this, "view_installation");
            case FINISH:
            default:
                return Res.string(this, "back_to_home");
        }
    }

    private void handleAction() {
        switch (failureAction) {
            case OPEN_PLAY:
                PlayStore.open(this);
                finishWithFade();
                break;
            case OPEN_DETAILS:
                startActivity(new Intent(this, InstallationActivity.class));
                finishWithFade();
                break;
            case FINISH:
            default:
                finishWithFade();
                break;
        }
    }

    private long appVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0)
                    .getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return 0L;
        }
    }

    private static String minecraftVersionName(PackageInfo info) {
        return info.versionName == null || info.versionName.isEmpty()
                ? "unknown" : info.versionName;
    }

    private static String deviceName() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (manufacturer.isEmpty()) {
            return model.isEmpty() ? "Android" : model;
        }
        String brand = Character.toUpperCase(manufacturer.charAt(0))
                + manufacturer.substring(1);
        if (model.isEmpty()) {
            return brand;
        }
        if (model.toLowerCase(Locale.US)
                .startsWith(manufacturer.toLowerCase(Locale.US))) {
            return model;
        }
        return brand + " " + model;
    }

    private static String describeError(Throwable error) {
        String message = error.getMessage();
        String type = error.getClass().getSimpleName();
        if (message == null || message.isEmpty()) {
            return type;
        }
        return type + ": " + message;
    }

    private void finishWithFade() {
        finish();
        applyFadeTransition();
    }

    @Override
    public void onBackPressed() {
        finishWithFade();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
