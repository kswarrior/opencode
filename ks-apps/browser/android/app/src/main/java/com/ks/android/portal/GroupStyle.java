package com.ks.android.portal;

import android.graphics.Color;

final class GroupStyle {
    static final String DEFAULT_ICON = "folder";
    static final int DEFAULT_COLOR = 0xFFF5F5F5;

    static final String[] ICON_KEYS = {
            "folder", "globe", "home", "search", "download", "shield", "key", "bell"
    };
    static final int[] COLORS = {
            0xFFF5F5F5, 0xFFE4E4E7, 0xFFD4D4D8, 0xFFA1A1AA,
            0xFFE4E4E7, 0xFF71717A, 0xFF52525B, 0xFF3F3F46
    };

    private GroupStyle() {
    }

    static int iconRes(String key) {
        if ("globe".equals(key)) {
            return R.drawable.ic_globe;
        }
        if ("home".equals(key)) {
            return R.drawable.ic_home;
        }
        if ("search".equals(key)) {
            return R.drawable.ic_search;
        }
        if ("download".equals(key)) {
            return R.drawable.ic_file_download;
        }
        if ("shield".equals(key)) {
            return R.drawable.ic_shield;
        }
        if ("key".equals(key)) {
            return R.drawable.ic_key;
        }
        if ("bell".equals(key)) {
            return R.drawable.ic_bell;
        }
        return R.drawable.ic_folder;
    }

    static String normalizeIcon(String key) {
        for (int i = 0; i < ICON_KEYS.length; i++) {
            if (ICON_KEYS[i].equals(key)) {
                return key;
            }
        }
        return DEFAULT_ICON;
    }

    static int normalizeColor(int color) {
        return color == 0 ? DEFAULT_COLOR : color;
    }

    static int softColor(int color) {
        return Color.argb(38, Color.red(color), Color.green(color), Color.blue(color));
    }
}
