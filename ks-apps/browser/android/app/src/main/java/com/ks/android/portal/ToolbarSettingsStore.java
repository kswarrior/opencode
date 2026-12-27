package com.ks.android.portal;

import android.content.Context;
import android.content.SharedPreferences;

final class ToolbarSettingsStore {
    static final String MODE_FIXED = "fixed";
    static final String MODE_MOVEABLE = "moveable";

    static final int MIN_SIZE_DP = 36;
    static final int MAX_SIZE_DP = 88;
    static final int DEFAULT_SIZE_DP = 56;
    static final int DEFAULT_COLOR = 0xFFE53935;
    static final int DEFAULT_EDGE = FloatingToolbarToggle.EDGE_RIGHT;

    static final int MIN_TOP_OPACITY = 30;
    static final int MAX_TOP_OPACITY = 100;
    static final int DEFAULT_TOP_OPACITY = 80;
    static final int MIN_TOP_RADIUS = 0;
    static final int MAX_TOP_RADIUS = 32;
    static final int DEFAULT_TOP_RADIUS = 18;
    static final int MIN_TOP_TINT = 0;
    static final int MAX_TOP_TINT = 50;
    static final int DEFAULT_TOP_TINT = 0;
    static final int MIN_TOP_SHEEN = 0;
    static final int MAX_TOP_SHEEN = 100;
    static final int DEFAULT_TOP_SHEEN = 0;
    static final int MIN_TOP_BUTTON_RADIUS = 0;
    static final int MAX_TOP_BUTTON_RADIUS = 24;
    static final int DEFAULT_TOP_BUTTON_RADIUS = 12;

    private static final String PREFS = "ks_toolbar_toggle";
    private static final String KEY_WIDTH = "width_dp";
    private static final String KEY_HEIGHT = "height_dp";
    private static final String KEY_COLOR = "color";
    private static final String KEY_MODE = "mode";
    private static final String KEY_DEFAULT_EDGE = "default_edge";
    private static final String KEY_EDGE = "edge";
    private static final String KEY_CENTER_X = "center_x";
    private static final String KEY_CENTER_Y = "center_y";
    private static final String KEY_ADDRESS_BAR_BOTTOM = "address_bar_bottom";
    private static final String KEY_TOP_SHOW_LOGO = "top_show_logo";
    private static final String KEY_TOP_SHOW_TABS = "top_show_tabs";
    private static final String KEY_TOP_SHOW_MENU = "top_show_menu";
    private static final String KEY_TOP_OPACITY = "top_opacity";
    private static final String KEY_TOP_RADIUS = "top_radius";
    private static final String KEY_TOP_TINT = "top_tint";
    private static final String KEY_TOP_SHEEN = "top_sheen";
    private static final String KEY_TOP_BORDERS = "top_borders";
    private static final String KEY_TOP_BOTTOM_ACCENT = "top_bottom_accent";
    private static final String KEY_TOP_BUTTON_RADIUS = "top_button_radius";

    private ToolbarSettingsStore() {
    }

    static int getWidthDp(Context context) {
        return clampSize(preferences(context).getInt(KEY_WIDTH, DEFAULT_SIZE_DP));
    }

    static int getHeightDp(Context context) {
        return clampSize(preferences(context).getInt(KEY_HEIGHT, DEFAULT_SIZE_DP));
    }

    static void setSizeDp(Context context, int widthDp, int heightDp) {
        preferences(context).edit()
                .putInt(KEY_WIDTH, clampSize(widthDp))
                .putInt(KEY_HEIGHT, clampSize(heightDp))
                .apply();
    }

    static int getColor(Context context) {
        int color = preferences(context).getInt(KEY_COLOR, DEFAULT_COLOR);
        return color == 0 ? DEFAULT_COLOR : color;
    }

    static void setColor(Context context, int color) {
        preferences(context).edit().putInt(KEY_COLOR, color).apply();
    }

    static String getMode(Context context) {
        String mode = preferences(context).getString(KEY_MODE, MODE_MOVEABLE);
        return MODE_FIXED.equals(mode) ? MODE_FIXED : MODE_MOVEABLE;
    }

    static void setMode(Context context, String mode) {
        preferences(context).edit()
                .putString(KEY_MODE, MODE_FIXED.equals(mode) ? MODE_FIXED : MODE_MOVEABLE)
                .apply();
    }

    static int getDefaultEdge(Context context) {
        return normalizeEdge(preferences(context).getInt(KEY_DEFAULT_EDGE, DEFAULT_EDGE));
    }

    static void setDefaultEdge(Context context, int edge) {
        preferences(context).edit().putInt(KEY_DEFAULT_EDGE, normalizeEdge(edge)).apply();
    }

    static boolean isAddressBarBottom(Context context) {
        return preferences(context).getBoolean(KEY_ADDRESS_BAR_BOTTOM, false);
    }

    static void setAddressBarBottom(Context context, boolean bottom) {
        preferences(context).edit().putBoolean(KEY_ADDRESS_BAR_BOTTOM, bottom).apply();
    }

    static boolean getTopShowLogo(Context context) {
        return preferences(context).getBoolean(KEY_TOP_SHOW_LOGO, true);
    }

    static void setTopShowLogo(Context context, boolean show) {
        preferences(context).edit().putBoolean(KEY_TOP_SHOW_LOGO, show).apply();
    }

    static boolean getTopShowTabs(Context context) {
        return preferences(context).getBoolean(KEY_TOP_SHOW_TABS, true);
    }

    static void setTopShowTabs(Context context, boolean show) {
        preferences(context).edit().putBoolean(KEY_TOP_SHOW_TABS, show).apply();
    }

    static boolean getTopShowMenu(Context context) {
        return preferences(context).getBoolean(KEY_TOP_SHOW_MENU, true);
    }

    static void setTopShowMenu(Context context, boolean show) {
        preferences(context).edit().putBoolean(KEY_TOP_SHOW_MENU, show).apply();
    }

    static int getTopOpacity(Context context) {
        return clampRange(preferences(context).getInt(KEY_TOP_OPACITY,
                DEFAULT_TOP_OPACITY), MIN_TOP_OPACITY, MAX_TOP_OPACITY);
    }

    static void setTopOpacity(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_TOP_OPACITY,
                        clampRange(value, MIN_TOP_OPACITY, MAX_TOP_OPACITY))
                .apply();
    }

    static int getTopRadius(Context context) {
        return clampRange(preferences(context).getInt(KEY_TOP_RADIUS,
                DEFAULT_TOP_RADIUS), MIN_TOP_RADIUS, MAX_TOP_RADIUS);
    }

    static void setTopRadius(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_TOP_RADIUS,
                        clampRange(value, MIN_TOP_RADIUS, MAX_TOP_RADIUS))
                .apply();
    }

    static int getTopTint(Context context) {
        return clampRange(preferences(context).getInt(KEY_TOP_TINT,
                DEFAULT_TOP_TINT), MIN_TOP_TINT, MAX_TOP_TINT);
    }

    static void setTopTint(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_TOP_TINT,
                        clampRange(value, MIN_TOP_TINT, MAX_TOP_TINT))
                .apply();
    }

    static int getTopSheen(Context context) {
        return clampRange(preferences(context).getInt(KEY_TOP_SHEEN,
                DEFAULT_TOP_SHEEN), MIN_TOP_SHEEN, MAX_TOP_SHEEN);
    }

    static void setTopSheen(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_TOP_SHEEN,
                        clampRange(value, MIN_TOP_SHEEN, MAX_TOP_SHEEN))
                .apply();
    }

    static boolean getTopBorders(Context context) {
        return preferences(context).getBoolean(KEY_TOP_BORDERS, true);
    }

    static void setTopBorders(Context context, boolean borders) {
        preferences(context).edit().putBoolean(KEY_TOP_BORDERS, borders).apply();
    }

    static boolean getTopBottomAccent(Context context) {
        return preferences(context).getBoolean(KEY_TOP_BOTTOM_ACCENT, true);
    }

    static void setTopBottomAccent(Context context, boolean accent) {
        preferences(context).edit().putBoolean(KEY_TOP_BOTTOM_ACCENT, accent).apply();
    }

    static int getTopButtonRadius(Context context) {
        return clampRange(preferences(context).getInt(KEY_TOP_BUTTON_RADIUS,
                DEFAULT_TOP_BUTTON_RADIUS),
                MIN_TOP_BUTTON_RADIUS, MAX_TOP_BUTTON_RADIUS);
    }

    static void setTopButtonRadius(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_TOP_BUTTON_RADIUS,
                        clampRange(value, MIN_TOP_BUTTON_RADIUS, MAX_TOP_BUTTON_RADIUS))
                .apply();
    }

    static int getSavedEdge(Context context) {
        return normalizeEdge(preferences(context).getInt(KEY_EDGE, getDefaultEdge(context)));
    }

    static float getSavedCenterX(Context context) {
        return preferences(context).getFloat(KEY_CENTER_X, -1f);
    }

    static float getSavedCenterY(Context context) {
        return preferences(context).getFloat(KEY_CENTER_Y, -1f);
    }

    static void savePosition(Context context, int edge, float centerX, float centerY) {
        preferences(context).edit()
                .putInt(KEY_EDGE, normalizeEdge(edge))
                .putFloat(KEY_CENTER_X, centerX)
                .putFloat(KEY_CENTER_Y, centerY)
                .apply();
    }

    static void reset(Context context) {
        preferences(context).edit().clear().apply();
    }

    static String summary(Context context) {
        String mode = getMode(context);
        String position = getMode(context).equals(MODE_FIXED)
                ? context.getString(positionLabelRes(getDefaultEdge(context)))
                : context.getString(positionLabelRes(getSavedEdge(context)));
        return context.getString(R.string.toolbar_summary,
                context.getString(modeLabelRes(mode)), position,
                getTopOpacity(context));
    }

    static int modeLabelRes(String mode) {
        return MODE_FIXED.equals(mode)
                ? R.string.toolbar_mode_fixed
                : R.string.toolbar_mode_moveable;
    }

    static int positionLabelRes(int edge) {
        switch (edge) {
            case FloatingToolbarToggle.EDGE_LEFT:
                return R.string.toolbar_position_left;
            case FloatingToolbarToggle.EDGE_TOP:
                return R.string.toolbar_position_top;
            case FloatingToolbarToggle.EDGE_BOTTOM:
                return R.string.toolbar_position_bottom;
            case FloatingToolbarToggle.EDGE_NONE:
                return R.string.toolbar_position_center;
            default:
                return R.string.toolbar_position_right;
        }
    }

    private static int clampSize(int value) {
        if (value < MIN_SIZE_DP) {
            return MIN_SIZE_DP;
        }
        return Math.min(value, MAX_SIZE_DP);
    }

    private static int clampRange(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }

    private static int normalizeEdge(int edge) {
        if (edge < FloatingToolbarToggle.EDGE_NONE
                || edge > FloatingToolbarToggle.EDGE_BOTTOM) {
            return DEFAULT_EDGE;
        }
        return edge;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
