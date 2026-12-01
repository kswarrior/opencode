package com.ks.android.mcpe.launcher;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages the app-private KS library. Imports and exports use the system
 * document picker so no broad storage permission is required.
 */
public class StorageActivity extends BaseActivity {

    static final String EXTRA_SECTION = "section";

    private static final String TAG = "KsStorageActivity";
    private static final int REQUEST_IMPORT = 71;
    private static final int REQUEST_EXPORT = 72;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<File> files = new ArrayList<>();

    private String section = StorageManager.SECTION_WORLDS;
    private File pendingExport;
    private boolean busy;

    private TextView tabWorlds;
    private TextView tabAddons;
    private TextView tabBackups;
    private TextView sectionTitle;
    private TextView sectionMeta;
    private TextView sectionDesc;
    private TextView importView;
    private TextView backupView;
    private TextView refreshView;
    private TextView backView;
    private LinearLayout listView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(Res.layout(this, "activity_storage"));

        String requested = getIntent().getStringExtra(EXTRA_SECTION);
        if (StorageManager.isSection(requested)) {
            section = requested;
        }

        View brand = findViewById(Res.view(this, "storage_brand"));
        TextView versionView = findViewById(
                Res.view(this, "storage_version_label"));
        tabWorlds = findViewById(Res.view(this, "storage_tab_worlds"));
        tabAddons = findViewById(Res.view(this, "storage_tab_addons"));
        tabBackups = findViewById(Res.view(this, "storage_tab_backups"));
        sectionTitle = findViewById(Res.view(this, "storage_section_title"));
        sectionMeta = findViewById(Res.view(this, "storage_section_meta"));
        sectionDesc = findViewById(Res.view(this, "storage_section_desc"));
        importView = findViewById(Res.view(this, "storage_import"));
        backupView = findViewById(Res.view(this, "storage_backup"));
        refreshView = findViewById(Res.view(this, "storage_refresh"));
        backView = findViewById(Res.view(this, "storage_back"));
        listView = findViewById(Res.view(this, "storage_list"));

        versionView.setText(getString(Res.string(this, "version_format"),
                appVersionName()));
        brand.setAlpha(0f);
        brand.animate().alpha(1f).setDuration(360L).start();

        tabWorlds.setOnClickListener(view ->
                selectSection(StorageManager.SECTION_WORLDS));
        tabAddons.setOnClickListener(view ->
                selectSection(StorageManager.SECTION_ADDONS));
        tabBackups.setOnClickListener(view ->
                selectSection(StorageManager.SECTION_BACKUPS));
        importView.setOnClickListener(view -> pickImport());
        backupView.setOnClickListener(view -> createBackup());
        refreshView.setOnClickListener(view -> renderSection());
        backView.setOnClickListener(view -> finishWithFade());

        renderSection();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy) {
            renderSection();
        }
    }

    private void selectSection(String next) {
        if (!StorageManager.isSection(next)) {
            return;
        }
        section = next;
        renderSection();
    }

    private void renderSection() {
        styleTab(tabWorlds, StorageManager.SECTION_WORLDS.equals(section));
        styleTab(tabAddons, StorageManager.SECTION_ADDONS.equals(section));
        styleTab(tabBackups, StorageManager.SECTION_BACKUPS.equals(section));

        sectionTitle.setText(Res.string(this, sectionTitleKey()));
        sectionDesc.setText(Res.string(this, sectionDescKey()));
        backupView.setVisibility(StorageManager.SECTION_BACKUPS.equals(section)
                ? View.VISIBLE : View.GONE);

        files.clear();
        files.addAll(StorageManager.list(this, section));
        long total = 0L;
        for (File file : files) {
            total += file.length();
        }
        sectionMeta.setText(getString(Res.string(this, "storage_count"),
                Integer.valueOf(files.size()),
                StorageManager.formatSize(total)));

        listView.removeAllViews();
        if (files.isEmpty()) {
            listView.addView(emptyView());
        } else {
            LayoutInflater inflater = LayoutInflater.from(this);
            for (File file : files) {
                View row = inflater.inflate(
                        Res.layout(this, "storage_row"), listView, false);
                TextView name = row.findViewById(
                        Res.view(this, "storage_row_name"));
                TextView meta = row.findViewById(
                        Res.view(this, "storage_row_meta"));
                name.setText(file.getName());
                meta.setText(getString(Res.string(this, "storage_item_meta"),
                        StorageManager.formatSize(file.length()),
                        StorageManager.formatDate(file.lastModified())));
                row.setOnClickListener(view -> showItemActions(file));
                listView.addView(row);
            }
        }
        applyBusy();
    }

    private void styleTab(TextView tab, boolean selected) {
        tab.setBackgroundResource(Res.drawable(this,
                selected ? "btn_sign_in" : "btn_secondary"));
        tab.setTextColor(selected
                ? Res.color(this, "black") : Res.color(this, "white"));
        tab.setSelected(selected);
    }

    private int sectionTitleKey() {
        switch (section) {
            case StorageManager.SECTION_ADDONS:
                return Res.string(this, "storage_addons");
            case StorageManager.SECTION_BACKUPS:
                return Res.string(this, "storage_backups");
            case StorageManager.SECTION_WORLDS:
            default:
                return Res.string(this, "storage_worlds");
        }
    }

    private int sectionDescKey() {
        switch (section) {
            case StorageManager.SECTION_ADDONS:
                return Res.string(this, "storage_addons_desc");
            case StorageManager.SECTION_BACKUPS:
                return Res.string(this, "storage_backups_desc");
            case StorageManager.SECTION_WORLDS:
            default:
                return Res.string(this, "storage_worlds_desc");
        }
    }

    private View emptyView() {
        TextView empty = new TextView(this);
        empty.setText(Res.string(this, "storage_empty"));
        empty.setTextColor(Res.color(this, "gray_500"));
        empty.setTextSize(11f);
        empty.setGravity(Gravity.CENTER);
        empty.setLetterSpacing(0.10f);
        empty.setPadding(0, dp(34), 0, dp(34));
        return empty;
    }

    private void showItemActions(File file) {
        boolean backup = StorageManager.SECTION_BACKUPS.equals(section);
        String[] actions = backup
                ? new String[]{
                        getString(Res.string(this, "storage_restore")),
                        getString(Res.string(this, "storage_export")),
                        getString(Res.string(this, "storage_delete"))}
                : new String[]{
                        getString(Res.string(this, "storage_export")),
                        getString(Res.string(this, "storage_delete"))};
        new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setItems(actions, (dialog, which) -> {
                    if (backup) {
                        if (which == 0) {
                            confirmRestore(file);
                        } else if (which == 1) {
                            startExport(file);
                        } else {
                            confirmDelete(file);
                        }
                    } else if (which == 0) {
                        startExport(file);
                    } else {
                        confirmDelete(file);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmRestore(File file) {
        new AlertDialog.Builder(this)
                .setTitle(Res.string(this, "storage_restore_title"))
                .setMessage(Res.string(this, "storage_restore_message"))
                .setPositiveButton(Res.string(this, "storage_restore"),
                        (dialog, which) -> performRestore(file))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void performRestore(File file) {
        if (busy) {
            return;
        }
        setBusy(true);
        executor.execute(() -> {
            try {
                int restored = StorageManager.restoreBackup(this, file);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    setBusy(false);
                    renderSection();
                    Toast.makeText(this, getString(
                                    Res.string(this, "storage_restore_done"),
                                    Integer.valueOf(restored)),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Throwable error) {
                Log.e(TAG, "Could not restore backup", error);
                showErrorLater("storage_restore_failed");
            }
        });
    }

    private void confirmDelete(File file) {
        new AlertDialog.Builder(this)
                .setTitle(Res.string(this, "storage_delete_title"))
                .setMessage(getString(Res.string(this,
                        "storage_delete_message"), file.getName()))
                .setPositiveButton(Res.string(this, "storage_delete"),
                        (dialog, which) -> performDelete(file))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void performDelete(File file) {
        if (busy) {
            return;
        }
        setBusy(true);
        executor.execute(() -> {
            boolean deleted = StorageManager.delete(file);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                setBusy(false);
                renderSection();
                Toast.makeText(this, Res.string(this, deleted
                                ? "storage_deleted" : "storage_delete_failed"),
                        Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void pickImport() {
        if (busy) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        } catch (RuntimeException error) {
            Log.e(TAG, "No document picker available", error);
            Toast.makeText(this, Res.string(this, "storage_import_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startExport(File file) {
        if (busy || file == null) {
            return;
        }
        pendingExport = file;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(StorageManager.mimeType(file));
        intent.putExtra(Intent.EXTRA_TITLE, file.getName());
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        } catch (RuntimeException error) {
            Log.e(TAG, "No document creator available", error);
            pendingExport = null;
            Toast.makeText(this, Res.string(this, "storage_export_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void createBackup() {
        if (busy) {
            return;
        }
        setBusy(true);
        executor.execute(() -> {
            try {
                File backup = StorageManager.createBackup(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    setBusy(false);
                    section = StorageManager.SECTION_BACKUPS;
                    renderSection();
                    showBackupCreated(backup);
                });
            } catch (Throwable error) {
                Log.e(TAG, "Could not create backup", error);
                showErrorLater("storage_backup_failed");
            }
        });
    }

    private void showBackupCreated(File file) {
        new AlertDialog.Builder(this)
                .setTitle(Res.string(this, "storage_backup_created"))
                .setMessage(getString(Res.string(this,
                        "storage_backup_created_message"),
                        file.getName(),
                        StorageManager.formatSize(file.length())))
                .setPositiveButton(Res.string(this, "storage_export"),
                        (dialog, which) -> startExport(file))
                .setNegativeButton(Res.string(this, "close"), null)
                .show();
    }

    private void performImport(Uri uri) {
        final String target = section;
        setBusy(true);
        executor.execute(() -> {
            try {
                String name = StorageManager.importDocument(this, uri, target);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    setBusy(false);
                    renderSection();
                    Toast.makeText(this, getString(Res.string(this,
                                    "storage_import_done"), name),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Throwable error) {
                Log.e(TAG, "Could not import document", error);
                showErrorLater("storage_import_failed");
            }
        });
    }

    private void performExport(Uri uri, File file) {
        setBusy(true);
        executor.execute(() -> {
            try {
                StorageManager.export(file, getContentResolver(), uri);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    setBusy(false);
                    Toast.makeText(this, Res.string(this, "storage_export_done"),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Throwable error) {
                Log.e(TAG, "Could not export document", error);
                showErrorLater("storage_export_failed");
            }
        });
    }

    private void showErrorLater(String messageKey) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            setBusy(false);
            Toast.makeText(this, Res.string(this, messageKey),
                    Toast.LENGTH_LONG).show();
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        applyBusy();
    }

    private void applyBusy() {
        boolean enabled = !busy;
        importView.setEnabled(enabled);
        backupView.setEnabled(enabled);
        refreshView.setEnabled(enabled);
        importView.setAlpha(enabled ? 1f : 0.5f);
        backupView.setAlpha(enabled ? 1f : 0.5f);
        refreshView.setAlpha(enabled ? 1f : 0.5f);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                performImport(data.getData());
            }
            return;
        }
        if (requestCode == REQUEST_EXPORT) {
            File file = pendingExport;
            pendingExport = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && file != null) {
                performExport(data.getData(), file);
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void finishWithFade() {
        if (busy) {
            Toast.makeText(this, Res.string(this, "storage_busy"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        finish();
        applyFadeTransition();
    }

    @Override
    public void onBackPressed() {
        finishWithFade();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
