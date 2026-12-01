package com.ks.android.mcpe.launcher;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class InstallationActivity extends BaseActivity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private long requestId;

    private TextView statusView;
    private TextView detailView;
    private TextView stateValue;
    private TextView packageValue;
    private TextView versionValue;
    private TextView buildValue;
    private TextView deviceAbiValue;
    private TextView gameAbiValue;
    private TextView installerValue;
    private TextView launchValue;
    private TextView pinValue;
    private TextView certValue;
    private TextView playView;
    private TextView launchView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(Res.layout(this, "activity_installation"));

        statusView = findViewById(Res.view(this, "ks_installation_status"));
        detailView = findViewById(Res.view(this, "ks_installation_detail"));
        stateValue = findViewById(Res.view(this, "ks_installation_value_state"));
        packageValue = findViewById(Res.view(this, "ks_installation_value_package"));
        versionValue = findViewById(Res.view(this, "ks_installation_value_version"));
        buildValue = findViewById(Res.view(this, "ks_installation_value_build"));
        deviceAbiValue = findViewById(Res.view(this, "ks_installation_value_device_abi"));
        gameAbiValue = findViewById(Res.view(this, "ks_installation_value_game_abi"));
        installerValue = findViewById(Res.view(this, "ks_installation_value_installer"));
        launchValue = findViewById(Res.view(this, "ks_installation_value_launch"));
        pinValue = findViewById(Res.view(this, "ks_installation_value_pin"));
        certValue = findViewById(Res.view(this, "ks_installation_value_cert"));
        playView = findViewById(Res.view(this, "ks_installation_play"));
        launchView = findViewById(Res.view(this, "ks_installation_launch"));

        TextView versionLabel = findViewById(
                Res.view(this, "ks_installation_version_label"));
        versionLabel.setText(getString(Res.string(this, "version_format"),
                appVersionName()));

        playView.setOnClickListener(view -> PlayStore.open(this));
        launchView.setOnClickListener(view -> {
            if (launchView.isEnabled()) {
                startActivity(new Intent(this, LaunchingActivity.class));
                applyFadeTransition();
            }
        });
        findViewById(Res.view(this, "ks_installation_refresh"))
                .setOnClickListener(view -> refresh());
        findViewById(Res.view(this, "ks_installation_back"))
                .setOnClickListener(view -> finishWithFade());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        final long request = ++requestId;
        setStatus(Res.string(this, "installation_status_checking"),
                Res.color(this, "gray_500"));
        detailView.setText(Res.string(this, "installation_status_checking"));
        playView.setVisibility(View.GONE);
        launchView.setEnabled(false);
        launchView.setAlpha(0.55f);

        executor.execute(() -> {
            final MinecraftInstallation installation =
                    MinecraftInstallation.inspect(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || request != requestId) {
                    return;
                }
                render(installation);
            });
        });
    }

    private void render(MinecraftInstallation installation) {
        packageValue.setText(MinecraftInstallation.PACKAGE);

        if (!installation.installed) {
            stateValue.setText(Res.string(this, "info_not_installed"));
            versionValue.setText(Res.string(this, "value_unknown"));
            buildValue.setText(Res.string(this, "value_unknown"));
            deviceAbiValue.setText(valueOrUnknown(installation.deviceAbi));
            gameAbiValue.setText(valueOrUnknown(installation.abi));
            installerValue.setText(valueOrUnknown(installation.installer));
            launchValue.setText(Res.string(this, "installation_value_none"));
            certValue.setText(Res.string(this, "installation_value_none"));
            pinValue.setText(Res.string(this, "installation_pin_none"));
            setStatus(Res.string(this, "installation_status_not_installed"),
                    Res.color(this, "gray_300"));
            detailView.setText(Res.string(this, "installation_detail_not_installed"));
            playView.setVisibility(View.VISIBLE);
            setLaunchEnabled(false);
            return;
        }

        stateValue.setText(getString(Res.string(this, "info_build"),
                installation.versionName,
                Long.valueOf(installation.versionCode)));
        versionValue.setText(valueOrUnknown(installation.versionName));
        buildValue.setText(String.valueOf(installation.versionCode));
        deviceAbiValue.setText(valueOrUnknown(installation.deviceAbi));
        gameAbiValue.setText(valueOrUnknown(installation.abi));
        installerValue.setText(valueOrUnknown(installation.installer));
        launchValue.setText(installation.launchable
                ? Res.string(this, "installation_value_available")
                : Res.string(this, "installation_value_not_launchable"));
        pinValue.setText(pinText(installation));
        certValue.setText(certificateText(installation));

        if (installation.trust == MinecraftInstallation.Trust.VERIFIED_PLAY) {
            if (!installation.launchable) {
                setStatus(Res.string(this, "installation_status_no_launch"),
                        Res.color(this, "gray_300"));
                detailView.setText(Res.string(this,
                        "installation_detail_no_launch"));
                playView.setVisibility(View.VISIBLE);
                setLaunchEnabled(false);
                return;
            }
            setStatus(Res.string(this, "installation_status_verified"),
                    Res.color(this, "white"));
            detailView.setText(verifiedDetail(installation.pinMode));
            playView.setVisibility(View.GONE);
            setLaunchEnabled(true);
            return;
        }

        int statusRes;
        int detailRes;
        switch (installation.trust) {
            case UNVERIFIED_SOURCE:
                statusRes = Res.string(this, "installation_status_unverified");
                detailRes = Res.string(this, "installation_detail_unverified");
                break;
            case CERT_MISMATCH:
                statusRes = Res.string(this, "installation_status_mismatch");
                detailRes = Res.string(this, "installation_detail_mismatch");
                break;
            case CERT_UNAVAILABLE:
                statusRes = Res.string(this,
                        "installation_status_cert_unavailable");
                detailRes = Res.string(this,
                        "installation_detail_cert_unavailable");
                break;
            case ERROR:
            default:
                statusRes = Res.string(this, "installation_status_error");
                detailRes = Res.string(this, "installation_detail_error");
                break;
        }
        setStatus(statusRes, Res.color(this, "gray_300"));
        detailView.setText(detailRes);
        playView.setVisibility(View.VISIBLE);
        setLaunchEnabled(false);
    }

    private void setLaunchEnabled(boolean enabled) {
        launchView.setEnabled(enabled);
        launchView.setAlpha(enabled ? 1f : 0.55f);
    }

    private void setStatus(int textRes, int color) {
        statusView.setText(textRes);
        statusView.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }

    private int verifiedDetail(MinecraftInstallation.PinMode pinMode) {
        switch (pinMode) {
            case BUILD_PIN:
                return Res.string(this, "installation_detail_verified_pin");
            case RECORDED:
                return Res.string(this, "installation_detail_verified_recorded");
            case CONTINUITY:
                return Res.string(this, "installation_detail_verified_continuity");
            default:
                return Res.string(this, "installation_detail_verified_recorded");
        }
    }

    private int pinText(MinecraftInstallation installation) {
        if (installation.trust == MinecraftInstallation.Trust.CERT_MISMATCH) {
            return Res.string(this, "installation_pin_mismatch");
        }
        switch (installation.pinMode) {
            case BUILD_PIN:
                return Res.string(this, "installation_pin_build");
            case RECORDED:
                return Res.string(this, "installation_pin_recorded");
            case CONTINUITY:
                return Res.string(this, "installation_pin_continuity");
            case NONE:
            default:
                return Res.string(this, "installation_pin_none");
        }
    }

    private String certificateText(MinecraftInstallation installation) {
        if (installation.certificateDigests.isEmpty()) {
            return getString(Res.string(this, "installation_value_none"));
        }
        return TextUtils.join("\n", installation.certificateDigests);
    }

    private String valueOrUnknown(String value) {
        return value == null || value.isEmpty()
                ? getString(Res.string(this, "value_unknown")) : value;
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
        ++requestId;
        executor.shutdownNow();
        super.onDestroy();
    }
}
