package com.ks.android.portal;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;

final class DialogStyle {
    private DialogStyle() {
    }

    static void apply(Context context, Dialog dialog) {
        if (context == null || dialog == null) {
            return;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        int width = WindowManager.LayoutParams.MATCH_PARENT;
        int size = DialogStyleStore.getSize(context);
        if (size < 100) {
            int screen = context.getResources().getDisplayMetrics().widthPixels;
            width = Math.max(dp(context, 260), Math.round(screen * size / 100f));
        }
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);

        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = DialogStyleStore.getDim(context) / 100f;
        params.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            int blur = DialogStyleStore.getBlur(context);
            if (blur > 0) {
                params.setBlurBehindRadius(dp(context, blur));
                params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            } else {
                params.setBlurBehindRadius(0);
                params.flags &= ~WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            }
        }
        window.setAttributes(params);

        View sheet = dialog.findViewById(R.id.dialogSheet);
        if (sheet != null) {
            int baseColor = BackgroundManager.glassColor(context);
            sheet.setBackground(buildSheet(context, DialogStyleStore.getShape(context),
                    DialogStyleStore.getGlassOpacity(context),
                    DialogStyleStore.getTint(context),
                    DialogStyleStore.getSheen(context),
                    DialogStyleStore.getBorders(context),
                    baseColor, BackgroundManager.glassBorderColor(baseColor)));
            sheet.setClipToOutline(true);
        }
        View decor = window.getDecorView();
        InnerPageStyler.styleStandalone(context, decor);
        installLayoutRefresh(context, decor);
    }

    private static void installLayoutRefresh(final Context context, final View decor) {
        if (decor == null) {
            return;
        }
        Object existing = decor.getTag(R.id.inner_page_style_layout_listener);
        if (existing instanceof ViewTreeObserver.OnGlobalLayoutListener) {
            return;
        }
        final ViewTreeObserver.OnGlobalLayoutListener listener =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        InnerPageStyler.styleStandalone(context, decor);
                    }
                };
        decor.setTag(R.id.inner_page_style_layout_listener, listener);
        decor.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                ViewTreeObserver observer = v.getViewTreeObserver();
                if (observer != null && observer.isAlive()) {
                    observer.removeOnGlobalLayoutListener(listener);
                }
                v.setTag(R.id.inner_page_style_layout_listener, null);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    static Drawable buildSheet(Context context, int shapeDp, int opacity, int tint,
                               int sheen, boolean borders) {
        int baseColor = BackgroundManager.glassColor(context);
        return buildSheet(context, shapeDp, opacity, tint, sheen, borders, baseColor,
                BackgroundManager.glassBorderColor(baseColor));
    }

    static Drawable buildSheet(Context context, int shapeDp, int opacity, int tint,
                               int sheen, boolean borders, int baseColor, int borderColor) {
        return new GlassDrawable(baseColor, borderColor, dp(context, shapeDp),
                opacity, tint, sheen, Math.max(1f, dp(context, 1)), borders);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
