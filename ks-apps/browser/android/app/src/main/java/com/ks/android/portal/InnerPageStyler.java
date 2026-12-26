package com.ks.android.portal;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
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

import java.lang.reflect.Constructor;

final class InnerPageStyler {
    static final int KIND_TABS_GROUP_ICON = -1;
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String[] CLASS_PREFIXES = {
            "android.widget.", "android.webkit.", "android.app.", "android.view."
    };

    private static final int COLOR_CARD = 0xFF141519;
    private static final int COLOR_INSET = 0xFF191B20;
    private static final int COLOR_BORDER = 0xFF292B30;
    private static final int COLOR_TEXT = 0xFFF5F5F5;
    private static final int COLOR_GLASS = 0x14FFFFFF;
    private static final int COLOR_ADD = 0x0AFFFFFF;
    private static final int COLOR_TAB_COUNT = 0x1FFFFFFF;
    private static final int COLOR_HEADER_HIGHLIGHT = 0x14FFFFFF;

    private InnerPageStyler() {
    }

    static final class Style {
        final int headerRadius;
        final int cardRadius;
        final int controlRadius;
        final int opacity;
        final boolean borders;

        Style(int headerRadius, int cardRadius, int controlRadius, int opacity,
              boolean borders) {
            this.headerRadius = headerRadius;
            this.cardRadius = cardRadius;
            this.controlRadius = controlRadius;
            this.opacity = opacity;
            this.borders = borders;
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
        applyToActivity(activity);
    }

    static Style currentStyle(Context context) {
        return new Style(
                InnerPageStyleStore.getHeaderRadius(context),
                InnerPageStyleStore.getCardRadius(context),
                InnerPageStyleStore.getControlRadius(context),
                InnerPageStyleStore.getOpacity(context),
                InnerPageStyleStore.getBorders(context));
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
        return activity != null && !(activity instanceof MainActivity);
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

    private static void traverse(Activity activity, View view, Style style, int version) {
        if (view == null) {
            return;
        }
        if (Boolean.TRUE.equals(view.getTag(R.id.inner_page_style_skip))) {
            return;
        }
        if (BackgroundManager.LAYER_TAG.equals(view.getTag())) {
            return;
        }
        applyView(activity, view, style, version);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                traverse(activity, group.getChildAt(i), style, version);
            }
        }
    }

    private static void applyView(Activity activity, View view, Style style, int version) {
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
            view.setBackground(buildGroupIcon(activity, color, style));
        } else if (isStyledBackground(kind)) {
            view.setBackground(buildBackground(activity, kind, style));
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
                || resId == R.drawable.bg_download_item
                || resId == R.drawable.bg_settings_row
                || resId == R.drawable.bg_toolbar_button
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
                || resId == R.drawable.bg_app_icon;
    }

    static Drawable buildBackground(Context context, int kind, Style style) {
        if (kind == R.drawable.bg_header_glass) {
            return buildHeader(context, style);
        }
        if (kind == R.drawable.bg_download_item) {
            return buildShape(context, style, radiusPx(context, style.cardRadius),
                    COLOR_CARD, COLOR_BORDER, 1f);
        }
        if (kind == R.drawable.bg_settings_row) {
            Drawable content = buildShape(context, style, radiusPx(context, style.cardRadius),
                    COLOR_CARD, COLOR_BORDER, 1f);
            return buildRipple(0x1FFFFFFF, content);
        }
        if (kind == R.drawable.bg_toolbar_button) {
            Drawable content = buildShape(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_GLASS, COLOR_BORDER, 1f);
            return buildRipple(0x26FFFFFF, content);
        }
        if (kind == R.drawable.bg_url_bar) {
            return buildUrlBar(context, style);
        }
        if (kind == R.drawable.bg_file_icon) {
            return buildShape(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_INSET, COLOR_BORDER, 1f);
        }
        if (kind == R.drawable.bg_about_logo) {
            return buildShape(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_CARD, COLOR_BORDER, 1f);
        }
        if (kind == R.drawable.bg_tab_counter) {
            Drawable content = buildShape(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_TAB_COUNT, COLOR_BORDER, 1f);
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
            return buildShape(context, style, radiusPx(context, style.cardRadius),
                    COLOR_INSET, COLOR_TEXT, 1f);
        }
        if (kind == R.drawable.bg_choice_card) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildShape(context, style, radiusPx(context, style.cardRadius),
                            COLOR_INSET, COLOR_TEXT, 1f));
            states.addState(StateSet.WILD_CARD,
                    buildShape(context, style, radiusPx(context, style.cardRadius),
                            COLOR_CARD, COLOR_BORDER, 1f));
            return states;
        }
        if (kind == R.drawable.bg_choice_card_add) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected},
                    buildDashedShape(context, style, radiusPx(context, style.cardRadius),
                            COLOR_INSET, COLOR_TEXT, 2f));
            states.addState(StateSet.WILD_CARD,
                    buildDashedShape(context, style, radiusPx(context, style.cardRadius),
                            COLOR_ADD, COLOR_BORDER, 1f));
            return states;
        }
        if (kind == R.drawable.bg_preview_add) {
            return buildDashedShape(context, style, radiusPx(context, style.smallRadius()),
                    COLOR_ADD, COLOR_BORDER, 1f);
        }
        if (kind == R.drawable.bg_app_icon) {
            return buildShape(context, style, radiusPx(context, style.smallRadius()),
                    Color.TRANSPARENT, 0, 0f);
        }
        return null;
    }

    private static Drawable buildHeader(Context context, Style style) {
        float radius = radiusPx(context, style.headerRadius);
        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.RECTANGLE);
        base.setColor(scaleAlpha(COLOR_CARD, style.opacity));
        base.setCornerRadii(new float[]{0f, 0f, 0f, 0f, radius, radius, radius, radius});
        if (style.borders) {
            base.setStroke(strokePx(context, 1f), COLOR_BORDER);
        }
        if (!style.borders) {
            return base;
        }
        return new HeaderDrawable(base,
                scaleAlpha(COLOR_HEADER_HIGHLIGHT, style.opacity),
                strokePx(context, 1f));
    }

    private static final class HeaderDrawable extends Drawable {
        private final GradientDrawable base;
        private final Paint highlightPaint = new Paint();
        private final int highlightColor;
        private final int highlightHeight;
        private int alpha = 255;

        HeaderDrawable(GradientDrawable base, int highlightColor, int highlightHeight) {
            this.base = base;
            this.highlightColor = highlightColor;
            this.highlightHeight = highlightHeight;
            highlightPaint.setStyle(Paint.Style.FILL);
            highlightPaint.setColor(highlightColor);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            base.setBounds(bounds);
            base.draw(canvas);
            if (highlightHeight > 0 && highlightPaint.getAlpha() > 0) {
                int bottom = Math.min(bounds.bottom, bounds.top + highlightHeight);
                if (bottom > bounds.top) {
                    canvas.drawRect(bounds.left, bounds.top, bounds.right, bottom,
                            highlightPaint);
                }
            }
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            base.setBounds(bounds);
        }

        @Override
        public int getAlpha() {
            return alpha;
        }

        @Override
        public void setAlpha(int alpha) {
            if (this.alpha == alpha) {
                return;
            }
            this.alpha = alpha;
            base.setAlpha(alpha);
            highlightPaint.setAlpha(Color.alpha(highlightColor) * alpha / 255);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            base.setColorFilter(colorFilter);
            highlightPaint.setColorFilter(colorFilter);
        }

        @Override
        public void getOutline(Outline outline) {
            base.setBounds(getBounds());
            base.getOutline(outline);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static Drawable buildPrimaryButton(Context context, Style style) {
        Drawable content = buildShape(context, style, radiusPx(context, style.controlRadius),
                COLOR_TEXT, 0, 0f);
        return buildRipple(0x33000000, content);
    }

    private static Drawable buildSecondaryButton(Context context, Style style) {
        Drawable content = buildShape(context, style, radiusPx(context, style.controlRadius),
                COLOR_INSET, COLOR_BORDER, 1f);
        return buildRipple(0x24FFFFFF, content);
    }

    private static Drawable buildDangerButton(Context context, Style style) {
        Drawable content = buildShape(context, style, radiusPx(context, style.controlRadius),
                COLOR_CARD, COLOR_TEXT, 1f);
        return buildRipple(0x24FFFFFF, content);
    }

    private static Drawable buildUrlBar(Context context, Style style) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                buildShape(context, style, radiusPx(context, style.controlRadius),
                        COLOR_INSET, COLOR_TEXT, 1f));
        states.addState(StateSet.WILD_CARD,
                buildShape(context, style, radiusPx(context, style.controlRadius),
                        COLOR_CARD, COLOR_BORDER, 1f));
        return states;
    }

    private static Drawable buildGroupIcon(Context context, int color, Style style) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        float radius = Math.round(style.groupRadius()
                * context.getResources().getDisplayMetrics().density);
        drawable.setCornerRadius(radius);
        drawable.setColor(scaleAlpha(color, style.opacity));
        return drawable;
    }

    private static GradientDrawable buildShape(Context context, Style style, float radiusPx,
                                               int fillColor, int strokeColor,
                                               float strokeWidthDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(scaleAlpha(fillColor, style.opacity));
        drawable.setCornerRadius(Math.max(0f, radiusPx));
        if (style.borders && strokeWidthDp > 0f && strokeColor != 0) {
            drawable.setStroke(strokePx(context, strokeWidthDp), strokeColor);
        }
        return drawable;
    }

    private static GradientDrawable buildDashedShape(Context context, Style style, float radiusPx,
                                                     int fillColor, int strokeColor,
                                                     float strokeWidthDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(scaleAlpha(fillColor, style.opacity));
        drawable.setCornerRadius(Math.max(0f, radiusPx));
        if (style.borders && strokeColor != 0) {
            float density = context.getResources().getDisplayMetrics().density;
            drawable.setStroke(strokePx(context, strokeWidthDp), strokeColor,
                    6f * density, 4f * density);
        }
        return drawable;
    }

    private static Drawable buildRipple(int color, Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(color), content, null);
    }

    private static float radiusPx(Context context, int radiusDp) {
        return radiusDp * context.getResources().getDisplayMetrics().density;
    }

    private static int strokePx(Context context, float widthDp) {
        int px = Math.round(widthDp * context.getResources().getDisplayMetrics().density);
        return Math.max(1, px);
    }

    private static int scaleAlpha(int color, int opacityPercent) {
        if (opacityPercent >= 100) {
            return color;
        }
        int alpha = (color >>> 24) & 0xFF;
        int scaled = Math.round(alpha * (opacityPercent / 100f));
        if (scaled < 0) {
            scaled = 0;
        } else if (scaled > 255) {
            scaled = 255;
        }
        return (color & 0x00FFFFFF) | (scaled << 24);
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
            return createLegacyView(context, name, prefix, attrs);
        }

        private View createLegacyView(Context context, String name, String prefix,
                                      AttributeSet attrs) throws ClassNotFoundException {
            String className = prefix != null ? prefix + name : name;
            ClassLoader loader = context.getClassLoader();
            if (loader == null) {
                loader = inflater.getContext().getClassLoader();
            }
            Class<? extends View> clazz = Class.forName(className, false, loader)
                    .asSubclass(View.class);
            try {
                Constructor<? extends View> constructor = clazz.getConstructor(
                        Context.class, AttributeSet.class);
                constructor.setAccessible(true);
                return constructor.newInstance(context, attrs);
            } catch (Exception e) {
                throw new RuntimeException("Unable to inflate " + className, e);
            }
        }
    }
}
