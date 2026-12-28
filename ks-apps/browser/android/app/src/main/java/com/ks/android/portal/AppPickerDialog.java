package com.ks.android.portal;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class AppPickerDialog {
    interface Listener {
        void onAppSelected(ApplicationInfo app);
    }

    private static final class Entry {
        final ApplicationInfo info;
        final String label;
        final Drawable icon;

        Entry(ApplicationInfo info, String label, Drawable icon) {
            this.info = info;
            this.label = label;
            this.icon = icon;
        }
    }

    private final Activity activity;
    private final String fileName;
    private final Listener listener;
    private final PackageManager packageManager;
    private final List<Entry> entries = new ArrayList<Entry>();
    private final AppAdapter adapter = new AppAdapter();
    private Dialog dialog;
    private ListView listView;
    private TextView emptyView;
    private volatile boolean dismissed;

    private AppPickerDialog(Activity activity, String fileName, Listener listener) {
        this.activity = activity;
        this.fileName = fileName == null ? "" : fileName;
        this.listener = listener;
        this.packageManager = activity.getPackageManager();
    }

    static void show(Activity activity, String fileName, Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        new AppPickerDialog(activity, fileName, listener).present();
    }

    private void present() {
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_app_picker);
        dialog.setCanceledOnTouchOutside(true);

        listView = dialog.findViewById(R.id.appPickerList);
        emptyView = dialog.findViewById(R.id.appPickerEmpty);
        TextView fileView = dialog.findViewById(R.id.appPickerFile);

        fileView.setText(fileName);
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view,
                                    int position, long id) {
                if (position < 0 || position >= entries.size()) {
                    return;
                }
                Entry entry = entries.get(position);
                dialog.dismiss();
                if (listener != null) {
                    listener.onAppSelected(entry.info);
                }
            }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface dialogInterface) {
                dismissed = true;
                dialog = null;
            }
        });

        dialog.show();
        DialogStyle.apply(activity, dialog);

        loadApps();
    }

    private void loadApps() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Entry> loaded = new ArrayList<Entry>();
                try {
                    Intent launcher = new Intent(Intent.ACTION_MAIN);
                    launcher.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> resolved = packageManager.queryIntentActivities(
                            launcher, 0);
                    Set<String> seenPackages = new HashSet<String>();
                    for (ResolveInfo resolveInfo : resolved) {
                        if (resolveInfo == null || resolveInfo.activityInfo == null) {
                            continue;
                        }
                        ApplicationInfo info = resolveInfo.activityInfo.applicationInfo;
                        if (info == null || TextUtils.isEmpty(info.packageName)) {
                            continue;
                        }
                        if (activity.getPackageName().equals(info.packageName)) {
                            continue;
                        }
                        if (!seenPackages.add(info.packageName)) {
                            continue;
                        }
                        if (!info.enabled || !resolveInfo.activityInfo.enabled) {
                            continue;
                        }
                        if (packageManager.getLaunchIntentForPackage(info.packageName) == null) {
                            continue;
                        }
                        CharSequence label = info.loadLabel(packageManager);
                        String name = label == null ? "" : label.toString().trim();
                        if (TextUtils.isEmpty(name)) {
                            name = info.packageName;
                        }
                        Drawable icon;
                        try {
                            icon = packageManager.getApplicationIcon(info);
                        } catch (Exception exception) {
                            icon = null;
                        }
                        loaded.add(new Entry(info, name, icon));
                    }
                    Collections.sort(loaded, new Comparator<Entry>() {
                        @Override
                        public int compare(Entry left, Entry right) {
                            return left.label.compareToIgnoreCase(right.label);
                        }
                    });
                } catch (Exception ignored) {
                }
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (dismissed || dialog == null || activity.isFinishing()
                                || activity.isDestroyed()) {
                            return;
                        }
                        entries.clear();
                        entries.addAll(loaded);
                        adapter.notifyDataSetChanged();
                        emptyView.setText(loaded.isEmpty()
                                ? R.string.download_open_with_empty
                                : R.string.download_open_with_loading);
                        limitListHeight();
                    }
                });
            }
        }, "ks-app-picker").start();
    }

    private void limitListHeight() {
        if (listView == null || entries.isEmpty()) {
            return;
        }
        float density = activity.getResources().getDisplayMetrics().density;
        int estimated = Math.round(entries.size() * 62 * density);
        int maxHeight = Math.round(
                activity.getResources().getDisplayMetrics().heightPixels * 0.58f);
        if (estimated <= maxHeight) {
            return;
        }
        ViewGroup.LayoutParams params = listView.getLayoutParams();
        params.height = maxHeight;
        listView.setLayoutParams(params);
    }

    private final class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Entry getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(activity)
                        .inflate(R.layout.item_app_picker, parent, false);
                holder = new ViewHolder();
                holder.icon = convertView.findViewById(R.id.appPickerIcon);
                holder.label = convertView.findViewById(R.id.appPickerLabel);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }
            Entry entry = getItem(position);
            holder.label.setText(entry.label);
            if (entry.icon != null) {
                holder.icon.setImageDrawable(entry.icon);
                holder.icon.clearColorFilter();
                holder.icon.setPadding(0, 0, 0, 0);
            } else {
                holder.icon.setImageResource(R.drawable.ic_menu_open);
                holder.icon.setColorFilter(activity.getResources()
                        .getColor(R.color.ks_text));
                int padding = Math.round(9
                        * activity.getResources().getDisplayMetrics().density);
                holder.icon.setPadding(padding, padding, padding, padding);
            }
            return convertView;
        }
    }

    private static final class ViewHolder {
        ImageView icon;
        TextView label;
    }
}
