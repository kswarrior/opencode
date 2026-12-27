package com.ks.android.portal;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;

final class BackgroundManager {
    static final String LAYER_TAG = "ks_background_layer";
    private static final int WEB_IMAGE_SIZE = 1440;
    private static final int SCREEN_IMAGE_SIZE = 2048;

    private static final class LayerState {
        int width;
        int baseHeight;
    }

    private static String webCacheKey = "";
    private static String webCacheData = null;
    private static String defaultWebKey = "";
    private static String defaultWebData = null;
    private static String screenCacheKey = "";
    private static Bitmap screenCacheBitmap = null;

    private BackgroundManager() {
    }

    static void apply(Activity activity, String target) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        FrameLayout content = activity.findViewById(android.R.id.content);
        if (content == null) {
            return;
        }
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            if (LAYER_TAG.equals(content.getChildAt(i).getTag())) {
                content.removeViewAt(i);
            }
        }
        View root = null;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (!LAYER_TAG.equals(child.getTag())) {
                root = child;
                break;
            }
        }
        if (root == null) {
            return;
        }

        String value = BackgroundStore.getValue(activity, target);
        int dim = BackgroundStore.getDim(activity);
        root.setBackground(null);
        LayerState state = stateFor(content);
        updateBaseHeight(content, state);
        int layerHeight = state.baseHeight > 0
                ? state.baseHeight
                : ViewGroup.LayoutParams.MATCH_PARENT;

        View layer;
        Bitmap bitmap = null;
        if (BackgroundStore.isCustom(value)) {
            bitmap = decodeScreen(activity, BackgroundStore.customFileName(value));
        }
        if (bitmap != null) {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(bitmap);
            layer = image;
        } else {
            int index = BackgroundStore.isCustom(value)
                    ? BackgroundStore.DEFAULT_INDEX
                    : BackgroundStore.defaultIndex(value);
            int drawable = BackgroundStore.defaultDrawable(index);
            if (BackgroundStore.isBitmapDefault(index)) {
                ImageView image = new ImageView(activity);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setImageResource(drawable);
                layer = image;
            } else {
                View solid = new View(activity);
                solid.setBackgroundResource(drawable);
                layer = solid;
            }
        }
        layer.setTag(LAYER_TAG);
        layer.setTag(R.id.ks_background_image_layer, Boolean.TRUE);
        content.addView(layer, 0,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        layerHeight));

        if (dim > 0) {
            View overlay = new View(activity);
            overlay.setTag(LAYER_TAG);
            overlay.setBackgroundColor(Color.argb(Math.round(dim * 255f / 100f), 0, 0, 0));
            content.addView(overlay, 1,
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            layerHeight));
        }
        ensureLayoutTracking(content, state);
        InnerPageStyler.applyBackgroundBlur(activity);
    }

    private static LayerState stateFor(View content) {
        Object tag = content.getTag(R.id.ks_background_layer_state);
        if (tag instanceof LayerState) {
            return (LayerState) tag;
        }
        LayerState state = new LayerState();
        content.setTag(R.id.ks_background_layer_state, state);
        return state;
    }

    private static void ensureLayoutTracking(final ViewGroup content, final LayerState state) {
        if (content.getTag(R.id.ks_background_layer_listener) == null) {
            View.OnLayoutChangeListener listener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    Object tag = content.getTag(R.id.ks_background_layer_state);
                    if (tag instanceof LayerState) {
                        updateBaseHeight(content, (LayerState) tag);
                    }
                }
            };
            content.addOnLayoutChangeListener(listener);
            content.setTag(R.id.ks_background_layer_listener, listener);
        }
        updateBaseHeight(content, state);
    }

    private static void updateBaseHeight(ViewGroup content, LayerState state) {
        int width = content.getWidth();
        int height = content.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        boolean changed = false;
        if (state.width != width) {
            state.width = width;
            state.baseHeight = height;
            changed = true;
        } else if (height > state.baseHeight) {
            state.baseHeight = height;
            changed = true;
        }
        if (changed) {
            applyLayerHeight(content, state.baseHeight);
        }
    }

    private static void applyLayerHeight(ViewGroup content, int height) {
        if (height <= 0) {
            return;
        }
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (!LAYER_TAG.equals(child.getTag())) {
                continue;
            }
            ViewGroup.LayoutParams params = child.getLayoutParams();
            if (params != null && params.height != height) {
                params.height = height;
                child.setLayoutParams(params);
            }
        }
    }

    static Bitmap decodeThumbnail(Context context, String fileName, int maxSize) {
        return decode(BackgroundStore.customFile(context, fileName), maxSize);
    }

    private static Bitmap decodeScreen(Context context, String fileName) {
        File file = BackgroundStore.customFile(context, fileName);
        if (file == null || !file.isFile()) {
            return null;
        }
        String key = file.getAbsolutePath() + ":" + file.lastModified();
        if (key.equals(screenCacheKey) && screenCacheBitmap != null
                && !screenCacheBitmap.isRecycled()) {
            return screenCacheBitmap;
        }
        Bitmap bitmap = decode(file, SCREEN_IMAGE_SIZE);
        if (bitmap != null) {
            screenCacheKey = key;
            screenCacheBitmap = bitmap;
        }
        return bitmap;
    }

    static String defaultDataUrl(Context context, int index) {
        if (!BackgroundStore.isBitmapDefault(index)) {
            return null;
        }
        int resId = BackgroundStore.defaultDrawable(index);
        String key = "res:" + resId;
        if (key.equals(defaultWebKey)) {
            return defaultWebData;
        }
        Bitmap bitmap = BitmapFactory.decodeResource(context.getResources(), resId);
        if (bitmap == null) {
            return null;
        }
        String data = encodeDataUrl(bitmap);
        if (data == null) {
            return null;
        }
        defaultWebKey = key;
        defaultWebData = data;
        return data;
    }

    static String customDataUrl(Context context, String fileName) {
        File file = BackgroundStore.customFile(context, fileName);
        if (file == null || !file.isFile()) {
            return null;
        }
        String key = file.getAbsolutePath() + ":" + file.lastModified();
        if (key.equals(webCacheKey)) {
            return webCacheData;
        }
        Bitmap bitmap = decode(file, WEB_IMAGE_SIZE);
        if (bitmap == null) {
            return null;
        }
        String data = encodeDataUrl(bitmap);
        if (data == null) {
            return null;
        }
        webCacheKey = key;
        webCacheData = data;
        return data;
    }

    private static String encodeDataUrl(Bitmap bitmap) {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 84, stream);
        bitmap.recycle();
        return "data:image/jpeg;base64,"
                + Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP);
    }

    private static Bitmap decode(File file, int maxSize) {
        if (file == null || !file.isFile()) {
            return null;
        }
        String path = file.getAbsolutePath();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        while (largest / sample > maxSize) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, options);
    }
}
