package com.ks.android.portal;

import android.app.Activity;

final class PermissionDialog {
    interface Listener {
        void onSave(String value);
    }

    private static final String[] OPTION_VALUES = {
            SiteSettingsStore.PERMISSION_ASK,
            SiteSettingsStore.PERMISSION_ALLOWED,
            SiteSettingsStore.PERMISSION_BLOCKED
    };

    private static final int[] OPTION_LABELS = {
            R.string.value_ask_first,
            R.string.value_allowed,
            R.string.value_not_allowed
    };

    private static final int[] OPTION_ICONS = {
            R.drawable.ic_info,
            R.drawable.ic_shield,
            R.drawable.ic_close
    };

    private PermissionDialog() {
    }

    static void show(final Activity activity, int titleRes, String currentValue,
                     final Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final String selected = normalize(currentValue);
        final int[] ids = new int[OPTION_VALUES.length];
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[OPTION_VALUES.length];
        for (int i = 0; i < OPTION_VALUES.length; i++) {
            ids[i] = i;
            actions[i] = new KsDialog.MenuAction(OPTION_LABELS[i], OPTION_ICONS[i], true)
                    .checked(OPTION_VALUES[i].equals(selected));
        }
        KsDialog.menu(activity, titleRes, ids, actions, new KsDialog.ChoiceAction() {
            @Override
            public void run(int index) {
                if (listener != null) {
                    listener.onSave(OPTION_VALUES[index]);
                }
            }
        });
    }

    private static String normalize(String value) {
        if (SiteSettingsStore.PERMISSION_ALLOWED.equals(value)
                || SiteSettingsStore.PERMISSION_BLOCKED.equals(value)) {
            return value;
        }
        return SiteSettingsStore.PERMISSION_ASK;
    }
}
