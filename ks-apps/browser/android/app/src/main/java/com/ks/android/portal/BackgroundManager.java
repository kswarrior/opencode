package com.ks.android.portal;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.util.DisplayMetrics;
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
    private static final int SAMPLE_BASE = 0xFF08090B;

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

    static int glassColor(Context context) {
        int background = sampleBackground(context);
        return adaptGlassColor(background);
    }

    static int glassBorderColor(int glassColor) {
        int red = Math.min(255, Math.round(Color.red(glassColor)
                + (255 - Color.red(glassColor)) * 0.45f));
        int green = Math.min(255, Math.round(Color.green(glassColor)
                + (255 - Color.green(glassColor)) * 0.45f));
        int blue = Math.min(255, Math.round(Color.blue(glassColor)
                + (255 - Color.blue(glassColor)) * 0.45f));
        return Color.argb(0x40, red, green, blue);
    }

    private static int sampleBackground(Context context) {
        Activity activity = findActivity(context);
        if (activity != null) {
            int applied = sampleAppliedLayer(activity);
            if (applied != 0) {
                return applied;
            }
            int stored = sampleStoredBackground(activity, BackgroundStore.TARGET_HOME);
            if (stored != 0) {
                return stored;
            }
        }
        return SAMPLE_BASE;
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current != null) {
            if (current instanceof Activity) {
                return (Activity) current;
            }
            if (!(current instanceof ContextWrapper)) {
                return null;
            }
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == null || base == current) {
                return null;
            }
            current = base;
        }
        return null;
    }

    private static int sampleAppliedLayer(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            return 0;
        }
        ViewGroup group = (ViewGroup) content;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (!Boolean.TRUE.equals(child.getTag(R.id.ks_background_image_layer))) {
                continue;
            }
            Drawable drawable = child instanceof ImageView
                    ? ((ImageView) child).getDrawable() : child.getBackground();
            if (drawable == null) {
                continue;
            }
            int width = child.getWidth();
            int height = child.getHeight();
            if (width <= 0 || height <= 0) {
                DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
                width = metrics.widthPixels;
                height = metrics.heightPixels;
            }
            int color = sampleDrawable(drawable, width, height);
            if (color != 0) {
                return color;
            }
        }
        return 0;
    }

    private static int sampleStoredBackground(Context context, String target) {
        String value = BackgroundStore.getValue(context, target);
        if (BackgroundStore.isCustom(value)) {
            Bitmap bitmap = decodeScreen(context, BackgroundStore.customFileName(value));
            if (bitmap == null) {
                return 0;
            }
            Drawable drawable = new BitmapDrawable(context.getResources(), bitmap);
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            return sampleDrawable(drawable, metrics.widthPixels, metrics.heightPixels);
        }
        int index = BackgroundStore.defaultIndex(value);
        if (index < 0) {
            index = BackgroundStore.DEFAULT_INDEX;
        }
        Drawable drawable = context.getResources().getDrawable(
                BackgroundStore.defaultDrawable(index));
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return sampleDrawable(drawable, metrics.widthPixels, metrics.heightPixels);
    }

    private static int sampleDrawable(Drawable drawable, int viewWidth, int viewHeight) {
        int sampleWidth = 24;
        int sampleHeight = Math.max(8, Math.min(48,
                Math.round(24f * viewHeight / Math.max(1, viewWidth))));
        Bitmap bitmap = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(SAMPLE_BASE);
        if (drawable instanceof BitmapDrawable) {
            Bitmap source = ((BitmapDrawable) drawable).getBitmap();
            if (source == null) {
                bitmap.recycle();
                return 0;
            }
            drawBitmapCover(canvas, source, sampleWidth, sampleHeight);
        } else {
            Drawable copy = drawable.getConstantState() != null
                    ? drawable.getConstantState().newDrawable() : drawable;
            Rect oldBounds = copy == drawable ? new Rect(drawable.getBounds()) : null;
            canvas.save();
            canvas.scale(sampleWidth / (float) Math.max(1, viewWidth),
                    sampleHeight / (float) Math.max(1, viewHeight));
            copy.setBounds(0, 0, viewWidth, viewHeight);
            copy.draw(canvas);
            canvas.restore();
            if (oldBounds != null) {
                copy.setBounds(oldBounds);
            }
        }
        int color = dominantColor(bitmap);
        bitmap.recycle();
        return color;
    }

    private static void drawBitmapCover(Canvas canvas, Bitmap source, int width, int height) {
        if (source.getWidth() <= 0 || source.getHeight() <= 0) {
            return;
        }
        float scale = Math.max(width / (float) source.getWidth(),
                height / (float) source.getHeight());
        float dx = (width - source.getWidth() * scale) / 2f;
        float dy = (height - source.getHeight() * scale) / 2f;
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);
        canvas.drawBitmap(source, 0f, 0f, paint);
        canvas.restore();
    }

    private static int dominantColor(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        int[] counts = new int[4096];
        int[] redSums = new int[4096];
        int[] greenSums = new int[4096];
        int[] blueSums = new int[4096];
        for (int pixel : pixels) {
            if (Color.alpha(pixel) == 0) {
                continue;
            }
            int red = Color.red(pixel);
            int green = Color.green(pixel);
            int blue = Color.blue(pixel);
            int key = ((red >> 4) << 8) | ((green >> 4) << 4) | (blue >> 4);
            counts[key]++;
            redSums[key] += red;
            greenSums[key] += green;
            blueSums[key] += blue;
        }
        int bestKey = -1;
        int bestCount = 0;
        for (int key = 0; key < counts.length; key++) {
            if (counts[key] > bestCount) {
                bestCount = counts[key];
                bestKey = key;
            }
        }
        if (bestKey < 0) {
            return 0;
        }
        int count = counts[bestKey];
        return Color.rgb(redSums[bestKey] / count, greenSums[bestKey] / count,
                blueSums[bestKey] / count);
    }

    private static int adaptGlassColor(int background) {
        float[] hsv = new float[3];
        Color.colorToHSV(background, hsv);
        if (hsv[1] < 0.06f) {
            hsv[1] = 0f;
            hsv[2] = Math.max(0.09f, Math.min(0.20f, hsv[2] * 0.55f));
        } else {
            hsv[1] = Math.max(0.22f, Math.min(0.68f, hsv[1]));
            hsv[2] = Math.max(0.16f, Math.min(0.34f, hsv[2] * 0.72f));
        }
        return Color.HSVToColor(hsv);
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
