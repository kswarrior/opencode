package com.ks.android.portal;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.StateSet;

/**
 * Builds the browser toolbar surfaces strictly from the toolbar's own
 * preferences so other customization screens never restyle it.
 */
final class ToolbarStyler {
    private static final int COLOR_TOOLBAR = 0xFF1E2129;
    private static final int COLOR_BUTTON = 0xFF2A2F39;
    private static final int COLOR_URL = 0xFF14171C;
    private static final int COLOR_URL_FOCUSED = 0xFF20242C;
    private static final int COLOR_TABS = 0xFF4A4F59;
    private static final int COLOR_BORDER = 0x40FFFFFF;
    private static final int COLOR_RIPPLE = 0x33FFFFFF;
    private static final float BUTTON_CUT_DP = 12f;

    private ToolbarStyler() {
    }

    static Drawable toolbarBackground(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        float bottomEdge = ToolbarSettingsStore.getTopBottomAccent(context)
                ? 3f * density : 0f;
        return new GlassDrawable(
                COLOR_TOOLBAR,
                COLOR_BORDER,
                ToolbarSettingsStore.getTopRadius(context) * density,
                ToolbarSettingsStore.getTopOpacity(context),
                ToolbarSettingsStore.getTopTint(context),
                ToolbarSettingsStore.getTopSheen(context),
                Math.max(1f, density),
                ToolbarSettingsStore.getTopBorders(context),
                true, false, false, 0f, 0f, 0f, bottomEdge);
    }

    static Drawable buttonBackground(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int opacity = Math.max(ToolbarSettingsStore.MIN_TOP_OPACITY,
                Math.round(ToolbarSettingsStore.getTopOpacity(context) * 0.85f));
        float cut = BUTTON_CUT_DP * density;
        Drawable content = new GlassDrawable(
                COLOR_BUTTON,
                COLOR_BORDER,
                ToolbarSettingsStore.getTopButtonRadius(context) * density,
                opacity,
                ToolbarSettingsStore.getTopTint(context),
                ToolbarSettingsStore.getTopSheen(context),
                Math.max(1f, density),
                ToolbarSettingsStore.getTopBorders(context),
                false, false, false, 0f, 0f, 0f, 0f, cut);
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), content,
                octagonMask(cut));
    }

    static Drawable urlBarBackground(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        float radius = ToolbarSettingsStore.getTopButtonRadius(context) * density;
        int opacity = Math.max(ToolbarSettingsStore.MIN_TOP_OPACITY,
                Math.round(ToolbarSettingsStore.getTopOpacity(context) * 0.95f));
        int tint = ToolbarSettingsStore.getTopTint(context);
        int sheen = ToolbarSettingsStore.getTopSheen(context);
        float stroke = Math.max(1f, density);
        boolean borders = ToolbarSettingsStore.getTopBorders(context);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                new GlassDrawable(COLOR_URL_FOCUSED, COLOR_BORDER, radius, opacity,
                        tint, sheen, stroke, borders));
        states.addState(StateSet.WILD_CARD,
                new GlassDrawable(COLOR_URL, COLOR_BORDER, radius, opacity,
                        tint, sheen, stroke, borders));
        return states;
    }

    static Drawable tabsBackground(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int opacity = Math.max(10,
                Math.round(ToolbarSettingsStore.getTopOpacity(context) * 0.35f));
        float cut = BUTTON_CUT_DP * density;
        Drawable content = new GlassDrawable(
                COLOR_TABS,
                COLOR_BORDER,
                ToolbarSettingsStore.getTopButtonRadius(context) * density,
                opacity,
                ToolbarSettingsStore.getTopTint(context),
                ToolbarSettingsStore.getTopSheen(context),
                Math.max(1f, density),
                ToolbarSettingsStore.getTopBorders(context),
                false, false, false, 0f, 0f, 0f, 0f, cut);
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), content,
                octagonMask(cut));
    }

    private static Drawable octagonMask(float cut) {
        return new GlassDrawable(
                0xFFFFFFFF,
                0,
                0f,
                100,
                0,
                0,
                0f,
                false,
                false, false, false, 0f, 0f, 0f, 0f, cut);
    }
}
