package com.ks.android.portal;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.StateSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

final class InnerPageStyler {
    static final int KIND_TABS_GROUP_ICON = -1;
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String[] CLASS_PREFIXES = {
            "android.widget.", "android.webkit.", "android.app.", "android.view."
    };

    private static final int COLOR_CARD = 0xFF141519;
    private static final int COLOR_INSET = 0xFF191B20;
    private static final int COLOR_BORDER = 0x33FFFFFF;
    private static final int COLOR_TEXT = 0xFFF5F5F5;
    private static final int COLOR_GLASS = 0x14FFFFFF;
    private static final int COLOR_ADD = 0x0AFFFFFF;
    private static final int COLOR_TAB_COUNT = 0x1FFFFFFF;
    private static final int COLOR_TOAST = 0xFF191B20;

    private InnerPageStyler() {
    }

    static final class Style {
        final int headerRadius;
        final int cardRadius;
        final int controlRadius;
        final int opacity;
        final boolean borders;
        final int glassBlur;
        final int glassTint;
        final int glassSheen;

        Style(int headerRadius, int cardRadius, int controlRadius, int opacity,
              boolean borders) {
            this(headerRadius, cardRadius, controlRadius, opacity, borders,
                    InnerPageStyleStore.DEFAULT_GLASS_BLUR,
                    InnerPageStyleStore.DEFAULT_GLASS_TINT,
                    InnerPageStyleStore.DEFAULT_GLASS_SHEEN);
        }

        Style(int headerRadius, int cardRadius, int controlRadius, int opacity,
              boolean borders, int glassBlur, int glassTint, int glassSheen) {
            this.headerRadius = headerRadius;
            this.cardRadius = cardRadius;
            this.controlRadius = controlRadius;
            this.opacity = opacity;
            this.borders = borders;
            this.glassBlur = glassBlur;
            this.glassTint = glassTint;
            this.glassSheen = glassSheen;
        }

        int smallRadius() {
            return Math.max(0, cardRadius - 4);
        }

        int groupRadius() {
            return Math.max(0, cardRadius - 6);
        }
    }

    static void install(Application application) {
        if (application == null) {
            return;
        }
        application.registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override
                    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                        if (!shouldStyle(activity)) {
                            return;
                        }
                        installFactory(activity);
                    }

                    @Override
                    public void onActivityStarted(Activity activity) {
                    }

                    @Override
                    public void onActivityResumed(Activity activity) {
                        if (!shouldStyle(activity)) {
                            return;
                        }
                        applyToActivity(activity);
                        refreshWindowGlass(activity);
                    }

                    @Override
                    public void onActivityPaused(Activity activity) {
                    }

                    @Override
                    public void onActivityStopped(Activity activity) {
                    }

                    @Override
                    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                    }

                    @Override
                    public void onActivityDestroyed(Activity activity) {
                        removeLayoutListener(activity);
                    }
                });
    }

    static void refresh(Activity activity) {
        if (activity == null) {
            return;
        }
        applyToActivity(activity);
        refreshWindowGlass(activity);
    }

    static Style currentStyle(Context context) {
        return new Style(
                InnerPageStyleStore.getHeaderRadius(context),
                InnerPageStyleStore.getCardRadius(context),
                InnerPageStyleStore.getControlRadius(context),
                InnerPageStyleStore.getOpacity(context),
                InnerPageStyleStore.getBorders(context),
                InnerPageStyleStore.getGlassBlur(context),
                InnerPageStyleStore.getGlassTint(context),
                InnerPageStyleStore.getGlassSheen(context));
    }

    static void excludeSubtree(View view) {
        if (view != null) {
            view.setTag(R.id.inner_page_style_skip, Boolean.TRUE);
        }
    }

    static void setBackgroundResource(Activity activity, View view, int resId) {
        if (view == null) {
            return;
        }
        if (!isStyledBackground(resId)) {
            clearStyleTags(view);
            view.setBackgroundResource(resId);
            return;
        }
        Context context = activity != null ? activity : view.getContext();
        Style style = currentStyle(context);
        view.setTag(R.id.inner_page_style_kind, Integer.valueOf(resId));
        view.setTag(R.id.inner_page_style_arg, null);
        view.setBackground(buildBackground(context, resId, style));
        view.setTag(R.id.inner_page_style_version,
                Integer.valueOf(InnerPageStyleStore.getStyleVersion()));
    }

    static Drawable createBackground(Activity activity, int resId) {
        if (activity == null) {
            return null;
        }
        if (!isStyledBackground(resId)) {
            return activity.getResources().getDrawable(resId);
        }
        return buildBackground(activity, resId, currentStyle(activity));
    }

    static void styleStandalone(Context context, View root) {
        if (context == null || root == null) {
            return;
        }
        Style style = currentStyle(context);
        int version = InnerPageStyleStore.getStyleVersion();
        traverse(context, root, style, version);
    }

    static Drawable buildScrim(Context context) {
        return new GlassDrawable(0xFF07080A, 0, 0f, 92, 0, 0, 0f, false);
    }

    static void setGroupIconBackground(Activity activity, View view, int color) {
        if (view == null) {
            return;
        }
        Context context = activity != null ? activity : view.getContext();
        Style style = currentStyle(context);
        view.setTag(R.id.inner_page_style_kind, Integer.valueOf(KIND_TABS_GROUP_ICON));
        view.setTag(R.id.inner_page_style_arg, Integer.valueOf(color));
        view.setBackground(buildGroupIcon(context, color, style));
        view.setTag(R.id.inner_page_style_version,
                Integer.valueOf(InnerPageStyleStore.getStyleVersion()));
    }

    private static boolean shouldStyle(Activity activity) {
        return activity != null;
    }

    private static void installFactory(Activity activity) {
        LayoutInflater inflater = activity.getLayoutInflater();
        if (inflater == null) {
            return;
        }
        if (inflater.getFactory() != null || inflater.getFactory2() != null) {
            return;
        }
        try {
            inflater.setFactory2(new StylingFactory(inflater));
        } catch (RuntimeException ignored) {
        }
    }

    private static void applyToActivity(Activity activity) {
        if (!shouldStyle(activity) || activity.isFinishing()) {
            return;
        }
        styleContent(activity);
        applyBackgroundBlur(activity);
        View contentView = activity.findViewById(android.R.id.content);
        if (contentView != null) {
            ensureLayoutListener(activity, contentView);
        }
    }

    private static void styleContent(Activity activity) {
        View contentView = activity.findViewById(android.R.id.content);
        if (!(contentView instanceof ViewGroup)) {
            return;
        }
        Style style = currentStyle(activity);
        int version = InnerPageStyleStore.getStyleVersion();
        ViewGroup content = (ViewGroup) contentView;
        for (int i = 0; i < content.getChildCount(); i++) {
            traverse(activity, content.getChildAt(i), style, version);
        }
    }

    private static void refreshWindowGlass(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            View toggle = activity.findViewById(R.id.toolbarToggle);
            if (toggle != null) {
                toggle.invalidate();
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static void ensureLayoutListener(final Activity activity, final View contentView) {
        if (contentView.getTag(R.id.inner_page_style_layout_listener) != null) {
            return;
        }
        ViewTreeObserver.OnGlobalLayoutListener listener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (!shouldStyle(activity)) {
                    return;
                }
                styleContent(activity);
            }
        };
        contentView.setTag(R.id.inner_page_style_layout_listener, listener);
        contentView.getViewTreeObserver().addOnGlobalLayoutListener(listener);
    }

    private static void removeLayoutListener(Activity activity) {
        if (activity == null) {
            return;
        }
        View contentView = activity.findViewById(android.R.id.content);
        if (contentView == null) {
            return;
        }
        Object tag = contentView.getTag(R.id.inner_page_style_layout_listener);
        if (tag instanceof ViewTreeObserver.OnGlobalLayoutListener) {
            ViewTreeObserver observer = contentView.getViewTreeObserver();
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(
                        (ViewTreeObserver.OnGlobalLayoutListener) tag);
            }
        }
        contentView.setTag(R.id.inner_page_style_layout_listener, null);
    }

    private static void traverse(Context context, View view, Style style, int version) {
        if (view == null) {
            return;
        }
        if (Boolean.TRUE.equals(view.getTag(R.id.inner_page_style_skip))) {
            return;
        }
        if (BackgroundManager.LAYER_TAG.equals(view.getTag())) {
            return;
        }
        applyView(context, view, style, version);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                traverse(context, group.getChildAt(i), style, version);
            }
        }
    }

    private static void applyView(Context context, View view, Style style, int version) {
        Object kindTag = view.getTag(R.id.inner_page_style_kind);
        if (!(kindTag instanceof Integer)) {
            return;
        }
        int kind = ((Integer) kindTag).intValue();
        Object versionTag = view.getTag(R.id.inner_page_style_version);
        if (versionTag instanceof Integer && ((Integer) versionTag).intValue() == version) {
            return;
        }
        if (kind == KIND_TABS_GROUP_ICON) {
            Object argTag = view.getTag(R.id.inner_page_style_arg);
            int color = argTag instanceof Integer
                    ? ((Integer) argTag).intValue() : GroupStyle.DEFAULT_COLOR;
            view.setBackground(buildGroupIcon(context, color, style));
        } else if (isStyledBackground(kind)) {
            view.setBackground(buildBackground(context, kind, style));
        } else {
            return;
        }
        view.setTag(R.id.inner_page_style_version, Integer.valueOf(version));
    }

    private static void clearStyleTags(View view) {
        view.setTag(R.id.inner_page_style_kind, null);
        view.setTag(R.id.inner_page_style_arg, null);
        view.setTag(R.id.inner_page_style_version, null);
    }

    private static boolean isStyledBackground(int resId) {
        return resId == R.drawable.bg_header_glass
                || resId == R.drawable.bg_toolbar_glass
                || resId == R.drawable.bg_menu_glass
                || resId == R.drawable.bg_menu_item
                || resId == R.drawable.bg_group_picker_row
                || resId == R.drawable.bg_download_item
                || resId == R.drawable.bg_settings_row
                || resId == R.drawable.bg_settings_row_accent
                || resId == R.drawable.bg_toolbar_button
                || resId == R.drawable.bg_octagon_button
                || resId == R.drawable.bg_url_bar
                || resId == R.drawable.bg_file_icon
                || resId == R.drawable.bg_about_logo
                || resId == R.drawable.bg_tab_counter
                || resId == R.drawable.bg_primary_button
                || resId == R.drawable.bg_secondary_button
                || resId == R.drawable.bg_danger_button
                || resId == R.drawable.bg_choice_chip
                || resId == R.drawable.bg_choice_card
                || resId == R.drawable.bg_choice_card_selected
                || resId == R.drawable.bg_choice_card_add
                || resId == R.drawable.bg_preview_add
                || resId == R.drawable.bg_app_icon
                || resId == R.drawable.bg_toast
                || resId == R.drawable.bg_media_fab
                || resId == R.drawable.bg_page_style_input
                || resId == R.drawable.bg_version_tag
                || resId == R.drawable.bg_video_badge;
    }

    static Drawable buildBackground(Context context, int kind, Style style) {
        if (kind == R.drawable.bg_header_glass || kind == R.drawable.bg_toolbar_glass) {
            return buildHeader(context, style);
        }
        if (kind == R.drawable.bg_menu_glass) {
            int baseColor = BackgroundManager.glassColor(context);
            return buildGlass(context, style, radiusPx(context, style.cardRadius),
                    baseColor, BackgroundManager.glassBorderColor(baseColor), 1f,
                    false, false, false);
        }
        if (kind == R.drawable.bg_menu_item) {
            return buildMenuItem(context, style);
        }
        if (kind == R.drawable.bg_group_picker_row) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildGlass(context, style, radiusPx(context, style.cardRadius),
                            COLOR_INSET, COLOR_TEXT, 1f, false, false, false));
            states.addState(StateSet.WILD_CARD, buildMenuItem(context, style));
            return states;
        }
        if (kind == R.drawable.bg_download_item || kind == R.drawable.bg_about_logo) {
            return buildGlass(context, style, radiusPx(context,
                            kind == R.drawable.bg_about_logo ? style.smallRadius() : style.cardRadius),
                    COLOR_CARD, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_settings_row) {
            Drawable content = buildGlass(context, style, radiusPx(context, style.cardRadius),
                    COLOR_CARD, COLOR_BORDER, 1f, false, false, false);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_settings_row_accent) {
            Drawable content = buildGlass(context, style, radiusPx(context, style.cardRadius),
                    COLOR_CARD, COLOR_BORDER, 1f, false, false, false, true);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_toolbar_button) {
            Drawable content = buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_GLASS, COLOR_BORDER, 1f, false, false, false);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_octagon_button) {
            return buildOctagonButton(context, style);
        }
        if (kind == R.drawable.bg_url_bar) {
            return buildUrlBar(context, style);
        }
        if (kind == R.drawable.bg_file_icon) {
            return buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_INSET, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_tab_counter) {
            Drawable content = buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_TAB_COUNT, COLOR_BORDER, 1f, false, false, false);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_primary_button) {
            return buildPrimaryButton(context, style);
        }
        if (kind == R.drawable.bg_secondary_button) {
            return buildSecondaryButton(context, style);
        }
        if (kind == R.drawable.bg_danger_button) {
            return buildDangerButton(context, style);
        }
        if (kind == R.drawable.bg_choice_chip) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildPrimaryButton(context, style));
            states.addState(StateSet.WILD_CARD, buildSecondaryButton(context, style));
            return states;
        }
        if (kind == R.drawable.bg_choice_card_selected) {
            return buildGlass(context, style, radiusPx(context, style.cardRadius),
                    COLOR_INSET, COLOR_TEXT, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_choice_card) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildGlass(context, style, radiusPx(context, style.cardRadius),
                            COLOR_INSET, COLOR_TEXT, 1f, false, false, false));
            states.addState(StateSet.WILD_CARD,
                    buildGlass(context, style, radiusPx(context, style.cardRadius),
                            COLOR_CARD, COLOR_BORDER, 1f, false, false, false));
            return states;
        }
        if (kind == R.drawable.bg_choice_card_add) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildGlass(context, style, radiusPx(context, style.cardRadius),
                            COLOR_INSET, COLOR_TEXT, 2f, false, false, true));
            states.addState(StateSet.WILD_CARD,
                    buildGlass(context, style, radiusPx(context, style.cardRadius),
                            COLOR_ADD, COLOR_BORDER, 1f, false, false, true));
            return states;
        }
        if (kind == R.drawable.bg_preview_add) {
            return buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_ADD, COLOR_BORDER, 1f, false, false, true);
        }
        if (kind == R.drawable.bg_toast) {
            return buildGlass(context, style, radiusPx(context, style.controlRadius),
                    COLOR_TOAST, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_media_fab) {
            Drawable content = buildGlass(context, style, radiusPx(context, style.controlRadius),
                    COLOR_INSET, COLOR_BORDER, 1f, false, true, false);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_page_style_input) {
            return buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_INSET, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_version_tag) {
            return buildGlass(context, style, radiusPx(context, 999),
                    COLOR_TAB_COUNT, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_video_badge) {
            return buildGlass(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_TAB_COUNT, COLOR_BORDER, 1f, false, false, false);
        }
        if (kind == R.drawable.bg_app_icon) {
            GradientDrawable transparent = new GradientDrawable();
            transparent.setShape(GradientDrawable.RECTANGLE);
            transparent.setColor(0);
            transparent.setCornerRadius(radiusPx(context, style.smallRadius()));
            return transparent;
        }
        return null;
    }

    private static Drawable buildHeader(Context context, Style style) {
        return buildGlass(context, style, radiusPx(context, style.headerRadius),
                COLOR_CARD, COLOR_BORDER, 1f, true, false, false);
    }

    private static Drawable buildGlass(Context context, Style style, float radiusPx,
                                       int fillColor, int strokeColor, float strokeWidthDp,
                                       boolean bottomOnly, boolean oval, boolean dashed) {
        return buildGlass(context, style, radiusPx, fillColor, strokeColor, strokeWidthDp,
                bottomOnly, oval, dashed, false);
    }

    private static Drawable buildGlass(Context context, Style style, float radiusPx,
                                       int fillColor, int strokeColor, float strokeWidthDp,
                                       boolean bottomOnly, boolean oval, boolean dashed,
                                       boolean leftEdge) {
        float density = context.getResources().getDisplayMetrics().density;
        float strokePx = strokeWidthDp > 0f ? Math.max(1f, strokeWidthDp * density) : 0f;
        return new GlassDrawable(fillColor, strokeColor, radiusPx,
                style.opacity, style.glassTint, style.glassSheen, strokePx,
                style.borders, bottomOnly, oval, dashed,
                6f * density, 4f * density, leftEdge ? 3f * density : 0f);
    }

    private static Drawable buildOctagonButton(Context context, Style style) {
        float density = context.getResources().getDisplayMetrics().density;
        // A regular octagon in a square of side s has cut = s * (1 - 1 / sqrt(2)).
        float cut = 48f * (1f - 1f / (float) Math.sqrt(2.0)) * density;
        float strokePx = Math.max(1f, density);
        Drawable content = new GlassDrawable(COLOR_GLASS, COLOR_BORDER, 0f,
                style.opacity, style.glassTint, style.glassSheen, strokePx,
                style.borders, false, false, false, 0f, 0f, 0f, 0f, cut, false);
        Drawable mask = new GlassDrawable(0xFFFFFFFF, 0, 0f, 100, 0, 0, 0f,
                false, false, false, false, 0f, 0f, 0f, 0f, cut, false);
        return new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), content, mask);
    }

    private static Drawable buildPrimaryButton(Context context, Style style) {
        float density = context.getResources().getDisplayMetrics().density;
        Drawable content = new GlassDrawable(COLOR_TEXT, 0,
                radiusPx(context, style.controlRadius), style.opacity,
                style.glassTint, style.glassSheen, Math.max(1f, density), false);
        return buildRipple(0x33000000, content);
    }

    private static Drawable buildSecondaryButton(Context context, Style style) {
        Drawable content = buildGlass(context, style, radiusPx(context, style.controlRadius),
                COLOR_INSET, COLOR_BORDER, 1f, false, false, false);
        return buildRipple(0x26FFFFFF, content);
    }

    private static Drawable buildDangerButton(Context context, Style style) {
        Drawable content = buildGlass(context, style, radiusPx(context, style.controlRadius),
                COLOR_CARD, COLOR_TEXT, 1f, false, false, false);
        return buildRipple(0x26FFFFFF, content);
    }

    private static Drawable buildUrlBar(Context context, Style style) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                buildGlass(context, style, radiusPx(context, style.controlRadius),
                        COLOR_INSET, COLOR_TEXT, 1f, false, false, false));
        states.addState(StateSet.WILD_CARD,
                buildGlass(context, style, radiusPx(context, style.controlRadius),
                        COLOR_CARD, COLOR_BORDER, 1f, false, false, false));
        return states;
    }

    private static Drawable buildMenuItem(Context context, Style style) {
        StateListDrawable states = new StateListDrawable();
        int pressed = 0x29FFFFFF;
        states.addState(new int[]{android.R.attr.state_pressed},
                buildGlass(context, style, radiusPx(context, style.smallRadius()),
                        pressed, 0, 0f, false, false, false));
        states.addState(new int[]{android.R.attr.state_selected},
                buildGlass(context, style, radiusPx(context, style.smallRadius()),
                        pressed, 0, 0f, false, false, false));
        states.addState(new int[]{android.R.attr.state_focused},
                buildGlass(context, style, radiusPx(context, style.smallRadius()),
                        COLOR_GLASS, 0, 0f, false, false, false));
        states.addState(StateSet.WILD_CARD, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    private static Drawable buildGroupIcon(Context context, int color, Style style) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        float radius = Math.round(style.groupRadius()
                * context.getResources().getDisplayMetrics().density);
        drawable.setCornerRadius(radius);
        drawable.setColor(GlassDrawable.scaleAlpha(color, style.opacity));
        return drawable;
    }

    private static Drawable buildRipple(int color, Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(color), content, null);
    }

    private static float radiusPx(Context context, int radiusDp) {
        return radiusDp * context.getResources().getDisplayMetrics().density;
    }

    static void applyBackgroundBlur(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        int blurDp = InnerPageStyleStore.getGlassBlur(activity);
        float density = activity.getResources().getDisplayMetrics().density;
        float radius = Math.max(0f, blurDp * density);
        View contentView = activity.findViewById(android.R.id.content);
        if (!(contentView instanceof ViewGroup)) {
            return;
        }
        ViewGroup content = (ViewGroup) contentView;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (Boolean.TRUE.equals(child.getTag(R.id.ks_background_image_layer))) {
                setBackdropBlur(child, radius);
            }
        }
    }

    private static void setBackdropBlur(View view, float radius) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (radius > 0.1f) {
                view.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        radius, radius, android.graphics.Shader.TileMode.CLAMP));
            } else {
                view.setRenderEffect(null);
            }
        }
    }

    private static final class StylingFactory implements LayoutInflater.Factory2 {
        private final LayoutInflater inflater;

        StylingFactory(LayoutInflater inflater) {
            this.inflater = inflater;
        }

        @Override
        public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
            return createTaggedView(context, name, attrs);
        }

        @Override
        public View onCreateView(String name, Context context, AttributeSet attrs) {
            return createTaggedView(context, name, attrs);
        }

        private View createTaggedView(Context context, String name, AttributeSet attrs) {
            if (context == null || name == null || attrs == null) {
                return null;
            }
            int background = attrs.getAttributeResourceValue(ANDROID_NS, "background", 0);
            if (!isStyledBackground(background)) {
                return null;
            }
            View view = createRawView(context, name, attrs);
            if (view != null) {
                view.setTag(R.id.inner_page_style_kind, Integer.valueOf(background));
            }
            return view;
        }

        private View createRawView(Context context, String name, AttributeSet attrs) {
            try {
                if (name.indexOf('.') != -1) {
                    return inflateView(context, name, null, attrs);
                }
                for (int i = 0; i < CLASS_PREFIXES.length; i++) {
                    try {
                        View view = inflateView(context, name, CLASS_PREFIXES[i], attrs);
                        if (view != null) {
                            return view;
                        }
                    } catch (ClassNotFoundException ignored) {
                    }
                }
                return null;
            } catch (ClassNotFoundException e) {
                return null;
            }
        }

        private View inflateView(Context context, String name, String prefix, AttributeSet attrs)
                throws ClassNotFoundException {
            if (Build.VERSION.SDK_INT >= 29) {
                return inflater.createView(context, name, prefix, attrs);
            }
            return inflater.createView(name, prefix, attrs);
        }
    }
}
