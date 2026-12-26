package com.ks.android.portal;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

final class PageStyleStore {
    private static final String PREFS = "ks_customize";
    private static final String KEY_SHOW_HEADER = "page_show_header";
    private static final String KEY_SHOW_LOGO = "page_show_logo";
    private static final String KEY_SHOW_WORDMARK = "page_show_wordmark";
    private static final String KEY_TITLE = "page_title";
    private static final String KEY_TAGLINE = "page_tagline";
    private static final String KEY_LOGO_SCALE = "page_logo_scale";
    private static final String KEY_RADIUS = "page_radius";
    private static final String KEY_TILE_SIZE = "page_tile_size";
    private static final String KEY_GLOW = "page_glow";
    private static final String KEY_ORBS = "page_orbs";
    private static final String KEY_BEAM = "page_beam";
    private static final String KEY_HALO = "page_halo";

    static final int MIN_LOGO_SCALE = 70;
    static final int MAX_LOGO_SCALE = 140;
    static final int DEFAULT_LOGO_SCALE = 100;
    static final int MIN_RADIUS = 0;
    static final int MAX_RADIUS = 32;
    static final int DEFAULT_RADIUS = 15;
    static final int MIN_TILE_SIZE = 80;
    static final int MAX_TILE_SIZE = 140;
    static final int DEFAULT_TILE_SIZE = 100;
    private static final int MAX_TITLE_LENGTH = 32;
    private static final int MAX_TAGLINE_LENGTH = 48;

    private PageStyleStore() {
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean getShowHeader(Context context) {
        return preferences(context).getBoolean(KEY_SHOW_HEADER, true);
    }

    static boolean getShowLogo(Context context) {
        return preferences(context).getBoolean(KEY_SHOW_LOGO, true);
    }

    static boolean getShowWordmark(Context context) {
        return preferences(context).getBoolean(KEY_SHOW_WORDMARK, true);
    }

    static String getTitle(Context context) {
        return sanitize(preferences(context).getString(KEY_TITLE, ""), MAX_TITLE_LENGTH);
    }

    static String getTagline(Context context) {
        return sanitize(preferences(context).getString(KEY_TAGLINE, ""), MAX_TAGLINE_LENGTH);
    }

    static int getLogoScale(Context context) {
        return clampLogoScale(preferences(context).getInt(KEY_LOGO_SCALE, DEFAULT_LOGO_SCALE));
    }

    static int getRadius(Context context) {
        return clampRadius(preferences(context).getInt(KEY_RADIUS, DEFAULT_RADIUS));
    }

    static int getTileSize(Context context) {
        return clampTileSize(preferences(context).getInt(KEY_TILE_SIZE, DEFAULT_TILE_SIZE));
    }

    static boolean getGlow(Context context) {
        return preferences(context).getBoolean(KEY_GLOW, true);
    }

    static boolean getOrbs(Context context) {
        return preferences(context).getBoolean(KEY_ORBS, true);
    }

    static boolean getBeam(Context context) {
        return preferences(context).getBoolean(KEY_BEAM, true);
    }

    static boolean getHalo(Context context) {
        return preferences(context).getBoolean(KEY_HALO, true);
    }

    static void setShowHeader(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_SHOW_HEADER, value).apply();
    }

    static void setShowLogo(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_SHOW_LOGO, value).apply();
    }

    static void setShowWordmark(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_SHOW_WORDMARK, value).apply();
    }

    static void setTitle(Context context, String value) {
        preferences(context).edit()
                .putString(KEY_TITLE, sanitize(value, MAX_TITLE_LENGTH))
                .apply();
    }

    static void setTagline(Context context, String value) {
        preferences(context).edit()
                .putString(KEY_TAGLINE, sanitize(value, MAX_TAGLINE_LENGTH))
                .apply();
    }

    static void setLogoScale(Context context, int value) {
        preferences(context).edit()
                .putInt(KEY_LOGO_SCALE, clampLogoScale(value))
                .apply();
    }

    static void setRadius(Context context, int value) {
        preferences(context).edit().putInt(KEY_RADIUS, clampRadius(value)).apply();
    }

    static void setTileSize(Context context, int value) {
        preferences(context).edit().putInt(KEY_TILE_SIZE, clampTileSize(value)).apply();
    }

    static void setGlow(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_GLOW, value).apply();
    }

    static void setOrbs(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_ORBS, value).apply();
    }

    static void setBeam(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_BEAM, value).apply();
    }

    static void setHalo(Context context, boolean value) {
        preferences(context).edit().putBoolean(KEY_HALO, value).apply();
    }

    static void reset(Context context) {
        preferences(context).edit()
                .putBoolean(KEY_SHOW_HEADER, true)
                .putBoolean(KEY_SHOW_LOGO, true)
                .putBoolean(KEY_SHOW_WORDMARK, true)
                .putString(KEY_TITLE, "")
                .putString(KEY_TAGLINE, "")
                .putInt(KEY_LOGO_SCALE, DEFAULT_LOGO_SCALE)
                .putInt(KEY_RADIUS, DEFAULT_RADIUS)
                .putInt(KEY_TILE_SIZE, DEFAULT_TILE_SIZE)
                .putBoolean(KEY_GLOW, true)
                .putBoolean(KEY_ORBS, true)
                .putBoolean(KEY_BEAM, true)
                .putBoolean(KEY_HALO, true)
                .apply();
    }

    private static int clampLogoScale(int value) {
        return Math.max(MIN_LOGO_SCALE, Math.min(MAX_LOGO_SCALE, value));
    }

    private static int clampRadius(int value) {
        return Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, value));
    }

    private static int clampTileSize(int value) {
        return Math.max(MIN_TILE_SIZE, Math.min(MAX_TILE_SIZE, value));
    }

    private static String sanitize(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replace('\n', ' ').replace('\r', ' ').trim();
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength).trim();
        }
        return cleaned;
    }

    static String summary(Context context) {
        if (!getShowHeader(context)) {
            return context.getString(R.string.page_style_summary_hidden,
                    getRadius(context), getTileSize(context));
        }
        return context.getString(R.string.page_style_summary_value,
                getRadius(context), getTileSize(context));
    }

    static String json(Context context) {
        JSONObject result = new JSONObject();
        try {
            result.put("showHeader", getShowHeader(context));
            result.put("showLogo", getShowLogo(context));
            result.put("showWordmark", getShowWordmark(context));
            result.put("title", getTitle(context));
            result.put("tagline", getTagline(context));
            result.put("logoScale", getLogoScale(context));
            result.put("radius", getRadius(context));
            result.put("tileSize", getTileSize(context));
            result.put("glow", getGlow(context));
            result.put("orbs", getOrbs(context));
            result.put("beam", getBeam(context));
            result.put("halo", getHalo(context));
        } catch (Exception ignored) {
        }
        return result.toString();
    }
}
