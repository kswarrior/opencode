package com.ks.android.portal;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

final class DialogStyleStore {
    private static final String PREFS = "ks_customize";
    private static final String KEY_DIM = "dialog_dim";
    private static final String KEY_BLUR = "dialog_blur";
    private static final String KEY_SIZE = "dialog_size";
    private static final String KEY_SHAPE = "dialog_shape";
    private static final String KEY_GLASS = "dialog_glass_opacity";
    private static final String KEY_TINT = "dialog_glass_tint";
    private static final String KEY_SHEEN = "dialog_glass_sheen";
    private static final String KEY_BORDERS = "dialog_glass_borders";

    static final int MIN_DIM = 0;
    static final int MAX_DIM = 90;
    static final int MIN_BLUR = 0;
    static final int MAX_BLUR = 30;
    static final int MIN_SIZE = 70;
    static final int MAX_SIZE = 100;
    static final int MIN_SHAPE = 0;
    static final int MAX_SHAPE = 32;
    static final int MIN_GLASS = 30;
    static final int MAX_GLASS = 100;
    static final int MIN_TINT = 0;
    static final int MAX_TINT = 50;
    static final int MIN_SHEEN = 0;
    static final int MAX_SHEEN = 100;

    static final int DEFAULT_DIM = 62;
    static final int DEFAULT_BLUR = 12;
    static final int DEFAULT_SIZE = 100;
    static final int DEFAULT_SHAPE = 18;
    static final int DEFAULT_GLASS = 78;
    static final int DEFAULT_TINT = 14;
    static final int DEFAULT_SHEEN = 65;
    static final boolean DEFAULT_BORDERS = true;

    private DialogStyleStore() {
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int getDim(Context context) {
        return clampDim(preferences(context).getInt(KEY_DIM, DEFAULT_DIM));
    }

    static int getBlur(Context context) {
        return clampBlur(preferences(context).getInt(KEY_BLUR, DEFAULT_BLUR));
    }

    static int getSize(Context context) {
        return clampSize(preferences(context).getInt(KEY_SIZE, DEFAULT_SIZE));
    }

    static int getShape(Context context) {
        return clampShape(preferences(context).getInt(KEY_SHAPE, DEFAULT_SHAPE));
    }

    static int getGlassOpacity(Context context) {
        return clampGlass(preferences(context).getInt(KEY_GLASS, DEFAULT_GLASS));
    }

    static int getTint(Context context) {
        return clampTint(preferences(context).getInt(KEY_TINT, DEFAULT_TINT));
    }

    static int getSheen(Context context) {
        return clampSheen(preferences(context).getInt(KEY_SHEEN, DEFAULT_SHEEN));
    }

    static boolean getBorders(Context context) {
        return preferences(context).getBoolean(KEY_BORDERS, DEFAULT_BORDERS);
    }

    static void setDim(Context context, int value) {
        preferences(context).edit().putInt(KEY_DIM, clampDim(value)).apply();
    }

    static void setBlur(Context context, int value) {
        preferences(context).edit().putInt(KEY_BLUR, clampBlur(value)).apply();
    }

    static void setSize(Context context, int value) {
        preferences(context).edit().putInt(KEY_SIZE, clampSize(value)).apply();
    }

    static void setShape(Context context, int value) {
        preferences(context).edit().putInt(KEY_SHAPE, clampShape(value)).apply();
    }

    static void setGlassOpacity(Context context, int value) {
        preferences(context).edit().putInt(KEY_GLASS, clampGlass(value)).apply();
    }

    static void setTint(Context context, int value) {
        preferences(context).edit().putInt(KEY_TINT, clampTint(value)).apply();
    }

    static void setSheen(Context context, int value) {
        preferences(context).edit().putInt(KEY_SHEEN, clampSheen(value)).apply();
    }

    static void setBorders(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_BORDERS, value).apply();
    }

    static void reset(Context context) {
        preferences(context).edit()
                .putInt(KEY_DIM, DEFAULT_DIM)
                .putInt(KEY_BLUR, DEFAULT_BLUR)
                .putInt(KEY_SIZE, DEFAULT_SIZE)
                .putInt(KEY_SHAPE, DEFAULT_SHAPE)
                .putInt(KEY_GLASS, DEFAULT_GLASS)
                .putInt(KEY_TINT, DEFAULT_TINT)
                .putInt(KEY_SHEEN, DEFAULT_SHEEN)
                .putBoolean(KEY_BORDERS, DEFAULT_BORDERS)
                .apply();
    }

    static int clampDim(int value) {
        return Math.max(MIN_DIM, Math.min(MAX_DIM, value));
    }

    static int clampBlur(int value) {
        return Math.max(MIN_BLUR, Math.min(MAX_BLUR, value));
    }

    static int clampSize(int value) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, value));
    }

    static int clampShape(int value) {
        return Math.max(MIN_SHAPE, Math.min(MAX_SHAPE, value));
    }

    static int clampGlass(int value) {
        return Math.max(MIN_GLASS, Math.min(MAX_GLASS, value));
    }

    static int clampTint(int value) {
        return Math.max(MIN_TINT, Math.min(MAX_TINT, value));
    }

    static int clampSheen(int value) {
        return Math.max(MIN_SHEEN, Math.min(MAX_SHEEN, value));
    }

    static String summary(Context context) {
        return context.getString(R.string.dialog_style_summary_value,
                getDim(context), getShape(context), getGlassOpacity(context));
    }

    static String json(Context context) {
        JSONObject result = new JSONObject();
        try {
            result.put("dim", getDim(context));
            result.put("blur", getBlur(context));
            result.put("width", getSize(context));
            result.put("radius", getShape(context));
            result.put("glass", getGlassOpacity(context));
            result.put("tint", getTint(context));
            result.put("sheen", getSheen(context));
            result.put("borders", getBorders(context));
        } catch (Exception ignored) {
        }
        return result.toString();
    }
}
