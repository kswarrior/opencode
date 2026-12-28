package com.ks.android.portal;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;

public class UpdateActivity extends Activity {
    private static final int REQUEST_INSTALL_PERMISSION = 3101;

    private UpdateManager updateManager;
    private TextView currentVersion;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusDetail;
    private View changelogRow;
    private TextView changelogMeta;
    private TextView changelogText;
    private String renderedChangelogKey;
    private ProgressBar progress;
    private Button updateButton;
    private Button reinstallButton;
    private Button checkButton;

    private boolean downloading;
    private int downloadPercent = -1;
    private boolean checkThenReinstall;
    private File pendingInstall;

    private final UpdateManager.Listener updateListener = new UpdateManager.Listener() {
        @Override
        public void onUpdateStateChanged(String state) {
            if (!downloading) {
                renderState();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);

        ImageButton back = findViewById(R.id.updateBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        currentVersion = findViewById(R.id.updateCurrentVersion);
        statusIcon = findViewById(R.id.updateStatusIcon);
        statusTitle = findViewById(R.id.updateStatusTitle);
        statusDetail = findViewById(R.id.updateStatusDetail);
        changelogRow = findViewById(R.id.updateChangelogRow);
        changelogMeta = findViewById(R.id.updateChangelogMeta);
        changelogText = findViewById(R.id.updateChangelog);
        progress = findViewById(R.id.updateProgress);
        updateButton = findViewById(R.id.updateActionUpdate);
        reinstallButton = findViewById(R.id.updateActionReinstall);
        checkButton = findViewById(R.id.updateActionCheck);

        currentVersion.setText(getString(R.string.update_current_version,
                AppInfo.versionName(this)));

        updateManager = UpdateManager.getInstance(this);
        updateManager.addListener(updateListener);

        updateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                UpdateManager.ReleaseInfo info = updateManager.getLatest();
                if (info != null && UpdateManager.STATE_AVAILABLE.equals(
                        updateManager.getState())) {
                    startDownload(info);
                }
            }
        });
        reinstallButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                reinstall();
            }
        });
        checkButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                checkNow();
            }
        });

        renderState();
        updateManager.ensureChecked(30000L, new UpdateManager.CheckCallback() {
            @Override
            public void onChecked(String state, UpdateManager.ReleaseInfo info) {
                if (!downloading) {
                    renderState();
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_SETTINGS);
    }

    @Override
    protected void onDestroy() {
        if (updateManager != null) {
            updateManager.removeListener(updateListener);
        }
        super.onDestroy();
    }

    private void checkNow() {
        if (downloading || updateManager == null) {
            return;
        }
        checkThenReinstall = false;
        updateManager.checkForUpdates(new UpdateManager.CheckCallback() {
            @Override
            public void onChecked(String state, UpdateManager.ReleaseInfo info) {
                if (!downloading) {
                    renderState();
                }
            }
        });
        renderState();
    }

    private void reinstall() {
        if (downloading || updateManager == null) {
            return;
        }
        UpdateManager.ReleaseInfo info = updateManager.getLatest();
        if (info != null && !TextUtils.isEmpty(info.apkUrl)) {
            startDownload(info);
            return;
        }
        checkThenReinstall = true;
        updateManager.checkForUpdates(new UpdateManager.CheckCallback() {
            @Override
            public void onChecked(String state, UpdateManager.ReleaseInfo info) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                boolean proceed = checkThenReinstall;
                checkThenReinstall = false;
                if (!proceed) {
                    return;
                }
                if (info != null && !TextUtils.isEmpty(info.apkUrl)) {
                    startDownload(info);
                } else {
                    KsToast.show(UpdateActivity.this, R.string.update_download_no_info);
                }
            }
        });
        renderState();
    }

    private void startDownload(final UpdateManager.ReleaseInfo info) {
        if (downloading) {
            return;
        }
        downloading = true;
        downloadPercent = -1;
        renderState();
        updateManager.downloadApk(info, new UpdateManager.DownloadCallback() {
            @Override
            public void onProgress(int percent) {
                if (isFinishing() || isDestroyed() || !downloading) {
                    return;
                }
                downloadPercent = percent;
                renderState();
            }

            @Override
            public void onSuccess(final File apkFile,
                                  UpdateManager.ReleaseInfo releaseInfo) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                downloading = false;
                downloadPercent = -1;
                renderState();
                String version = releaseInfo == null ? ""
                        : (!TextUtils.isEmpty(releaseInfo.versionName)
                        ? releaseInfo.versionName
                        : String.valueOf(releaseInfo.versionCode));
                String message = TextUtils.isEmpty(version)
                        ? getString(R.string.update_install_confirm_message_unknown)
                        : getString(R.string.update_install_confirm_message, version);
                KsDialog.confirm(UpdateActivity.this,
                        R.string.update_install_confirm_title, message,
                        R.string.dialog_cancel, R.string.update_install_confirm_action,
                        false, new KsDialog.Action() {
                            @Override
                            public void run() {
                                if (!isFinishing() && !isDestroyed()) {
                                    installApk(apkFile);
                                }
                            }
                        });
            }

            @Override
            public void onError(String errorCode) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                downloading = false;
                downloadPercent = -1;
                renderState();
                int messageRes;
                if (UpdateManager.ERROR_NO_INFO.equals(errorCode)) {
                    messageRes = R.string.update_download_no_info;
                } else if (UpdateManager.ERROR_CHECKSUM.equals(errorCode)) {
                    messageRes = R.string.update_download_checksum_failed;
                } else if (UpdateManager.ERROR_SIGNATURE.equals(errorCode)) {
                    messageRes = R.string.update_download_signature_failed;
                } else if (UpdateManager.ERROR_STORAGE.equals(errorCode)) {
                    messageRes = R.string.update_download_storage_failed;
                } else {
                    messageRes = R.string.update_download_failed;
                }
                KsToast.show(UpdateActivity.this, messageRes);
            }
        });
    }

    private void renderState() {
        if (updateManager == null || isFinishing() || isDestroyed()) {
            return;
        }
        if (downloading) {
            statusTitle.setText(R.string.update_downloading_title);
            if (downloadPercent >= 0) {
                statusDetail.setText(getString(R.string.update_downloading, downloadPercent));
            } else {
                statusDetail.setText(R.string.update_downloading_unknown);
            }
            statusIcon.setImageTintList(ColorStateList.valueOf(resolveColor(R.color.ks_text)));
            renderChangelog(updateManager.getLatest());
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(downloadPercent < 0);
            if (downloadPercent >= 0) {
                progress.setProgress(downloadPercent);
            }
            setButtonEnabled(updateButton, false);
            setButtonEnabled(reinstallButton, false);
            setButtonEnabled(checkButton, false);
            return;
        }

        String state = updateManager.getState();
        UpdateManager.ReleaseInfo info = updateManager.getLatest();
        int titleRes = R.string.update_idle_title;
        int detailRes = R.string.update_idle_detail;
        String detail = null;
        int colorRes = R.color.ks_update_checking;
        boolean showProgress = false;
        boolean indeterminate = false;
        boolean canUpdate = false;

        if (UpdateManager.STATE_CHECKING.equals(state)) {
            titleRes = R.string.update_checking;
            detailRes = R.string.update_checking_detail;
            colorRes = R.color.ks_update_checking;
            showProgress = true;
            indeterminate = true;
        } else if (UpdateManager.STATE_AVAILABLE.equals(state) && info != null) {
            titleRes = R.string.update_available_title;
            detail = getString(R.string.update_available_detail, info.versionName);
            colorRes = R.color.ks_update_available;
            canUpdate = true;
        } else if (UpdateManager.STATE_LATEST.equals(state)) {
            titleRes = R.string.update_latest_title;
            detail = getString(R.string.update_latest_detail,
                    updateManager.getCurrentVersionName());
            colorRes = R.color.ks_update_latest;
        } else if (UpdateManager.STATE_ERROR.equals(state)) {
            titleRes = R.string.update_failed_title;
            detailRes = R.string.update_failed_detail;
            colorRes = R.color.ks_update_checking;
        }

        statusTitle.setText(titleRes);
        statusDetail.setText(detail != null ? detail : getString(detailRes));
        statusIcon.setImageTintList(ColorStateList.valueOf(resolveColor(colorRes)));
        renderChangelog(info);

        progress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        progress.setIndeterminate(indeterminate);
        if (showProgress) {
            progress.setProgress(0);
        }

        boolean checking = UpdateManager.STATE_CHECKING.equals(state);
        setButtonEnabled(updateButton, canUpdate && !checking);
        setButtonEnabled(reinstallButton, !checking);
        setButtonEnabled(checkButton, !checking);
    }

    private void renderChangelog(UpdateManager.ReleaseInfo info) {
        if (info == null) {
            changelogRow.setVisibility(View.GONE);
            return;
        }
        changelogRow.setVisibility(View.VISIBLE);
        String version = TextUtils.isEmpty(info.versionName)
                ? String.valueOf(info.versionCode) : info.versionName;
        if (TextUtils.isEmpty(info.publishedAt)) {
            changelogMeta.setText(getString(R.string.update_changelog_version, version));
        } else {
            changelogMeta.setText(getString(R.string.update_changelog_meta,
                    version, info.publishedAt));
        }
        String key = version + "|" + info.publishedAt + "|"
                + info.changelog.length() + "|" + info.changelog.hashCode();
        if (key.equals(renderedChangelogKey)) {
            return;
        }
        renderedChangelogKey = key;
        if (TextUtils.isEmpty(info.changelog)) {
            changelogText.setText(R.string.update_changelog_unavailable);
            changelogText.setTextColor(resolveColor(R.color.ks_muted));
            changelogText.setMovementMethod(null);
        } else {
            changelogText.setText(MarkdownRenderer.render(this, info.changelog));
            changelogText.setTextColor(resolveColor(R.color.ks_text));
            changelogText.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    private void setButtonEnabled(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.4f);
    }

    private void installApk(File apkFile) {
        if (apkFile == null || !apkFile.isFile()) {
            KsToast.show(this, R.string.update_install_failed);
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = apkFile;
            KsToast.show(this, R.string.update_install_permission_hint);
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())), REQUEST_INSTALL_PERMISSION);
            } catch (ActivityNotFoundException exception) {
                try {
                    startActivityForResult(new Intent(Settings.ACTION_SECURITY_SETTINGS),
                            REQUEST_INSTALL_PERMISSION);
                } catch (ActivityNotFoundException second) {
                    pendingInstall = null;
                    KsToast.show(this, R.string.update_install_permission_hint);
                }
            }
            return;
        }
        launchInstaller(apkFile);
    }

    private void launchInstaller(File apkFile) {
        try {
            Uri uri = DownloadFileProvider.getUriForFile(this, apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.update_install_failed);
        } catch (SecurityException exception) {
            KsToast.show(this, R.string.update_install_failed);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_INSTALL_PERMISSION) {
            return;
        }
        File file = pendingInstall;
        pendingInstall = null;
        if (file == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            KsToast.show(this, R.string.update_install_permission_hint);
            return;
        }
        launchInstaller(file);
    }

    private int resolveColor(int colorRes) {
        if (Build.VERSION.SDK_INT >= 23) {
            return getColor(colorRes);
        }
        return getResources().getColor(colorRes);
    }
}
