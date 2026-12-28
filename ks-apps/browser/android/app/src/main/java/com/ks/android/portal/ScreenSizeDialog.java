package com.ks.android.portal;

import android.app.Activity;
import android.app.Dialog;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class ScreenSizeDialog {
    interface Listener {
        void onScreenSizeChanged();
    }

    private ScreenSizeDialog() {
    }

    static void show(final Activity activity, final String url, final Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final String host = SiteSettingsStore.hostOf(url);
        final String selectedId = SiteSettingsStore.getScreenSizeId(activity, host);

        final List<SiteSettingsStore.ScreenSize> sizes =
                new ArrayList<SiteSettingsStore.ScreenSize>();
        sizes.add(new SiteSettingsStore.ScreenSize(
                SiteSettingsStore.SCREEN_DEFAULT, "", SiteSettingsStore.WIDTH_DEFAULT));
        sizes.add(new SiteSettingsStore.ScreenSize(
                SiteSettingsStore.SCREEN_PHONE, "", SiteSettingsStore.WIDTH_PHONE));
        sizes.add(new SiteSettingsStore.ScreenSize(
                SiteSettingsStore.SCREEN_TABLET, "", SiteSettingsStore.WIDTH_TABLET));
        sizes.add(new SiteSettingsStore.ScreenSize(
                SiteSettingsStore.SCREEN_DESKTOP, "", SiteSettingsStore.WIDTH_DESKTOP));
        sizes.addAll(SiteSettingsStore.customSizes(activity));

        final int defaultCount = 4;
        List<KsDialog.MenuAction> actionList = new ArrayList<KsDialog.MenuAction>();
        for (int i = 0; i < sizes.size(); i++) {
            final SiteSettingsStore.ScreenSize size = sizes.get(i);
            String width = size.width <= 0
                    ? activity.getString(R.string.screen_size_automatic)
                    : activity.getString(R.string.screen_size_value, size.width);
            CharSequence label = activity.getString(R.string.label_with_value,
                    SiteSettingsStore.sizeName(activity, size), width);
            KsDialog.MenuAction action = new KsDialog.MenuAction(label,
                    R.drawable.ic_screen_size, true).checked(size.id.equals(selectedId));
            if (i < defaultCount) {
                action.rowColumns(2);
            } else {
                action.rowColumns(1).removable(new Runnable() {
                    @Override
                    public void run() {
                        boolean wasSelected = size.id.equals(
                                SiteSettingsStore.getScreenSizeId(activity, host));
                        if (SiteSettingsStore.removeCustomSize(activity, size.id)) {
                            if (wasSelected) {
                                SiteSettingsStore.setScreenSizeId(activity, host,
                                        SiteSettingsStore.SCREEN_DEFAULT);
                                if (listener != null) {
                                    listener.onScreenSizeChanged();
                                }
                            }
                            show(activity, url, listener);
                        }
                    }
                });
            }
            actionList.add(action);
        }
        final int addPosition = actionList.size();
        actionList.add(new KsDialog.MenuAction(R.string.screen_size_add,
                R.drawable.ic_add, true).rowColumns(2));

        final KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);
        final int[] ids = new int[actions.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i;
        }
        KsDialog.menu(activity, R.string.site_menu_screen_size, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index < sizes.size()) {
                            SiteSettingsStore.setScreenSizeId(activity, host,
                                    sizes.get(index).id);
                            if (listener != null) {
                                listener.onScreenSizeChanged();
                            }
                        } else if (index == addPosition) {
                            showAddDialog(activity, host, listener);
                        }
                    }
                }, false, null, null);
    }

    private static void showAddDialog(final Activity activity, final String host,
                                      final Listener listener) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_add_screen_size);
        dialog.setCanceledOnTouchOutside(true);

        final EditText nameView = dialog.findViewById(R.id.screenSizeNameInput);
        final EditText widthView = dialog.findViewById(R.id.screenSizeWidthInput);
        OctagonIconView cancel = dialog.findViewById(R.id.screenSizeCancel);
        OctagonIconView save = dialog.findViewById(R.id.screenSizeSave);
        OctagonButtons.apply(cancel, activity.getString(R.string.dialog_cancel),
                R.drawable.ic_close);
        OctagonButtons.apply(save, activity.getString(R.string.dialog_add),
                R.drawable.ic_add);

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                save(activity, dialog, nameView, widthView, host, listener);
            }
        });
        widthView.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    save(activity, dialog, nameView, widthView, host, listener);
                    return true;
                }
                return false;
            }
        });

        dialog.show();
        DialogStyle.apply(activity, dialog);
        nameView.requestFocus();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    private static void save(Activity activity, Dialog dialog, EditText nameView,
                             EditText widthView, String host, Listener listener) {
        String name = nameView.getText().toString().trim();
        if (TextUtils.isEmpty(name)) {
            nameView.setError(activity.getString(R.string.screen_size_name_required));
            nameView.requestFocus();
            return;
        }
        int width;
        try {
            width = Integer.parseInt(widthView.getText().toString().trim());
        } catch (NumberFormatException exception) {
            width = 0;
        }
        if (width < 320 || width > 4096) {
            widthView.setError(activity.getString(R.string.screen_size_invalid_width));
            widthView.requestFocus();
            return;
        }
        String id = SiteSettingsStore.addCustomSize(activity, name, width);
        SiteSettingsStore.setScreenSizeId(activity, host, id);
        dialog.dismiss();
        if (listener != null) {
            listener.onScreenSizeChanged();
        }
    }
}
