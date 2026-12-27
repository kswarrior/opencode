package com.ks.android.portal;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

final class InnerPageStyleStore {
    private static final String PREFS = "ks_customize";
    private static final String KEY_HEADER_RADIUS = "inner_page_header_radius";
    private static final String KEY_CARD_RADIUS = "inner_page_card_radius";
    private static final String KEY_CONTROL_RADIUS = "inner_page_control_radius";
    private static final String KEY_OPACITY = "inner_page_opacity";
    private static final String KEY_BORDERS = "inner_page_borders";
    private static final String KEY_GLASS_BLUR = "inner_page_glass_blur";
    private static final String KEY_GLASS_TINT = "inner_page_glass_tint";
    private static final String KEY_GLASS_SHEEN = "inner_page_glass_sheen";

    static final int MIN_RADIUS = 0;
    static final int MAX_RADIUS = 32;
    static final int DEFAULT_HEADER_RADIUS = 18;
    static final int DEFAULT_CARD_RADIUS = 16;
    static final int DEFAULT_CONTROL_RADIUS = 14;
    static final int MIN_OPACITY = 30;
    static final int MAX_OPACITY = 100;
    static final int DEFAULT_OPACITY = 74;
    static final boolean DEFAULT_BORDERS = true;
    static final int MIN_GLASS_BLUR = 0;
    static final int MAX_GLASS_BLUR = 30;
    static final int DEFAULT_GLASS_BLUR = 14;
    static final int MIN_GLASS_TINT = 0;
    static final int MAX_GLASS_TINT = 50;
    static final int DEFAULT_GLASS_TINT = 14;
    static final int MIN_GLASS_SHEEN = 0;
    static final int MAX_GLASS_SHEEN = 100;
    static final int DEFAULT_GLASS_SHEEN = 65;

    private static final AtomicInteger STYLE_VERSION = new AtomicInteger(1);

    private InnerPageStyleStore() {
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int getHeaderRadius(Context context) {
        return clampRadius(preferences(context).getInt(KEY_HEADER_RADIUS,
                DEFAULT_HEADER_RADIUS));
    }

    static int getCardRadius(Context context) {
        return clampRadius(preferences(context).getInt(KEY_CARD_RADIUS,
                DEFAULT_CARD_RADIUS));
    }

    static int getControlRadius(Context context) {
        return clampRadius(preferences(context).getInt(KEY_CONTROL_RADIUS,
                DEFAULT_CONTROL_RADIUS));
    }

    static int getOpacity(Context context) {
        return clampOpacity(preferences(context).getInt(KEY_OPACITY, DEFAULT_OPACITY));
    }

    static boolean getBorders(Context context) {
        return preferences(context).getBoolean(KEY_BORDERS, DEFAULT_BORDERS);
    }

    static int getGlassBlur(Context context) {
        return clampGlassBlur(preferences(context).getInt(KEY_GLASS_BLUR,
                DEFAULT_GLASS_BLUR));
    }

    static int getGlassTint(Context context) {
        return clampGlassTint(preferences(context).getInt(KEY_GLASS_TINT,
                DEFAULT_GLASS_TINT));
    }

    static int getGlassSheen(Context context) {
        return clampGlassSheen(preferences(context).getInt(KEY_GLASS_SHEEN,
                DEFAULT_GLASS_SHEEN));
    }

    static void setHeaderRadius(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_HEADER_RADIUS, clampRadius(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setCardRadius(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_CARD_RADIUS, clampRadius(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setControlRadius(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_CONTROL_RADIUS, clampRadius(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setOpacity(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_OPACITY, clampOpacity(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setBorders(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_BORDERS, value).apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setGlassBlur(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_GLASS_BLUR, clampGlassBlur(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setGlassTint(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_GLASS_TINT, clampGlassTint(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void setGlassSheen(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_GLASS_SHEEN, clampGlassSheen(value))
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static void reset(Context context) {
        preferences(context).edit()
                .putInt(KEY_HEADER_RADIUS, DEFAULT_HEADER_RADIUS)
                .putInt(KEY_CARD_RADIUS, DEFAULT_CARD_RADIUS)
                .putInt(KEY_CONTROL_RADIUS, DEFAULT_CONTROL_RADIUS)
                .putInt(KEY_OPACITY, DEFAULT_OPACITY)
                .putBoolean(KEY_BORDERS, DEFAULT_BORDERS)
                .putInt(KEY_GLASS_BLUR, DEFAULT_GLASS_BLUR)
                .putInt(KEY_GLASS_TINT, DEFAULT_GLASS_TINT)
                .putInt(KEY_GLASS_SHEEN, DEFAULT_GLASS_SHEEN)
                .apply();
        STYLE_VERSION.incrementAndGet();
    }

    static int getStyleVersion() {
        return STYLE_VERSION.get();
    }

    static int clampRadius(int value) {
        return Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, value));
    }

    static int clampOpacity(int value) {
        return Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, value));
    }

    static int clampGlassBlur(int value) {
        return Math.max(MIN_GLASS_BLUR, Math.min(MAX_GLASS_BLUR, value));
    }

    static int clampGlassTint(int value) {
        return Math.max(MIN_GLASS_TINT, Math.min(MAX_GLASS_TINT, value));
    }

    static int clampGlassSheen(int value) {
        return Math.max(MIN_GLASS_SHEEN, Math.min(MAX_GLASS_SHEEN, value));
    }

    static String summary(Context context) {
        if (!getBorders(context)) {
            return context.getString(R.string.inner_page_style_summary_no_borders,
                    getHeaderRadius(context), getCardRadius(context),
                    getOpacity(context), getGlassBlur(context));
        }
        return context.getString(R.string.inner_page_style_summary_value,
                getHeaderRadius(context), getCardRadius(context),
                getOpacity(context), getGlassBlur(context));
    }

    static String json(Context context) {
        JSONObject result = new JSONObject();
        try {
            result.put("headerRadius", getHeaderRadius(context));
            result.put("cardRadius", getCardRadius(context));
            result.put("controlRadius", getControlRadius(context));
            result.put("opacity", getOpacity(context));
            result.put("borders", getBorders(context));
            result.put("blur", getGlassBlur(context));
            result.put("tint", getGlassTint(context));
            result.put("sheen", getGlassSheen(context));
        } catch (Exception ignored) {
        }
        return result.toString();
    }
}
