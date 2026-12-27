package com.ks.android.portal;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

final class GroupStyle {
    static final String DEFAULT_ICON = "folder";
    static final int DEFAULT_COLOR = 0xFFF5F5F5;
    static final String CUSTOM_ICON_PREFIX = "svg:";
    static final int MAX_SVG_LENGTH = 20000;

    static final String[] ICON_KEYS = {
            "folder", "globe", "home", "search", "download", "shield", "key", "bell",
            "bookmark", "history", "image", "video", "calendar", "pin", "settings", "info"
    };
    static final int[] COLORS = {
            0xFFF5F5F5, 0xFFE4E4E7, 0xFFA1A1AA, 0xFF71717A,
            0xFFEF4444, 0xFFF97316, 0xFFF59E0B, 0xFFEAB308,
            0xFF84CC16, 0xFF22C55E, 0xFF10B981, 0xFF14B8A6,
            0xFF06B6D4, 0xFF0EA5E9, 0xFF3B82F6, 0xFF6366F1,
            0xFF8B5CF6, 0xFFA855F7, 0xFFD946EF, 0xFFEC4899,
            0xFFF43F5E, 0xFFFB7185, 0xFFA3E635, 0xFF34D399,
            0xFF2DD4BF, 0xFF38BDF8, 0xFF818CF8, 0xFFC084FC,
            0xFFFB923C, 0xFFFACC15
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
        if ("bookmark".equals(key)) {
            return R.drawable.ic_bookmark;
        }
        if ("history".equals(key)) {
            return R.drawable.ic_history;
        }
        if ("image".equals(key)) {
            return R.drawable.ic_image;
        }
        if ("video".equals(key)) {
            return R.drawable.ic_video_download;
        }
        if ("calendar".equals(key)) {
            return R.drawable.ic_calendar;
        }
        if ("pin".equals(key)) {
            return R.drawable.ic_pin;
        }
        if ("settings".equals(key)) {
            return R.drawable.ic_settings;
        }
        if ("info".equals(key)) {
            return R.drawable.ic_info;
        }
        return R.drawable.ic_folder;
    }

    static String normalizeIcon(String key) {
        if (key == null) {
            return DEFAULT_ICON;
        }
        String trimmed = key.trim();
        if (trimmed.startsWith(CUSTOM_ICON_PREFIX)) {
            String svg = trimmed.substring(CUSTOM_ICON_PREFIX.length()).trim();
            if (!svg.isEmpty() && svg.length() <= MAX_SVG_LENGTH) {
                return CUSTOM_ICON_PREFIX + svg;
            }
            return DEFAULT_ICON;
        }
        for (int i = 0; i < ICON_KEYS.length; i++) {
            if (ICON_KEYS[i].equals(trimmed)) {
                return ICON_KEYS[i];
            }
        }
        return DEFAULT_ICON;
    }

    static boolean isCustomIcon(String icon) {
        return icon != null && icon.startsWith(CUSTOM_ICON_PREFIX);
    }

    static String svgCode(String icon) {
        if (!isCustomIcon(icon)) {
            return "";
        }
        return icon.substring(CUSTOM_ICON_PREFIX.length()).trim();
    }

    static String customIcon(String svgCode) {
        String trimmed = svgCode == null ? "" : svgCode.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_SVG_LENGTH) {
            return DEFAULT_ICON;
        }
        return CUSTOM_ICON_PREFIX + trimmed;
    }

    static SvgIconDrawable svgDrawable(String icon, int color) {
        if (!isCustomIcon(icon)) {
            return null;
        }
        return SvgIconDrawable.create(svgCode(icon), color);
    }

    static Drawable iconDrawable(Context context, String icon, int color) {
        if (context == null) {
            return null;
        }
        if (isCustomIcon(icon)) {
            SvgIconDrawable custom = svgDrawable(icon, color);
            if (custom != null) {
                return custom;
            }
        }
        Drawable drawable = context.getResources().getDrawable(
                iconRes(isCustomIcon(icon) ? DEFAULT_ICON : icon));
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        return drawable;
    }

    static void applyIcon(ImageView view, String icon, int color) {
        if (view == null) {
            return;
        }
        if (isCustomIcon(icon)) {
            SvgIconDrawable custom = svgDrawable(icon, color);
            if (custom != null) {
                view.setColorFilter(null);
                view.setImageDrawable(custom);
                return;
            }
        }
        view.setImageResource(iconRes(isCustomIcon(icon) ? DEFAULT_ICON : icon));
        view.setColorFilter(color);
    }

    static int normalizeColor(int color) {
        return color == 0 ? DEFAULT_COLOR : color;
    }

    static int softColor(int color) {
        return Color.argb(38, Color.red(color), Color.green(color), Color.blue(color));
    }

    static Integer parseCustomColor(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() == 3) {
            StringBuilder expanded = new StringBuilder(6);
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                expanded.append(c).append(c);
            }
            value = expanded.toString();
        }
        if (value.length() == 6) {
            value = "FF" + value;
        }
        if (value.length() != 8) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value, 16);
            return Integer.valueOf((int) parsed);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    static String colorHex(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    static boolean isCustomColor(int color) {
        for (int i = 0; i < COLORS.length; i++) {
            if (COLORS[i] == color) {
                return false;
            }
        }
        return true;
    }
}
