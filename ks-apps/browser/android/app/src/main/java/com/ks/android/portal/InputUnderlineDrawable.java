package com.ks.android.portal;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import org.xmlpull.v1.XmlPullParser;

/**
 * Transparent input background with square corners and only the portal search
 * bar gradient line along the bottom edge.
 */
public final class InputUnderlineDrawable extends Drawable {
    private static final int EDGE_TOP = 0xFFFF1F1F;
    private static final int EDGE_MID = 0xFFB40000;
    private static final int EDGE_BOTTOM = 0xFF3D0000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float thickness = 2f;

    public InputUnderlineDrawable() {
        this(Resources.getSystem().getDisplayMetrics().density);
    }

    public InputUnderlineDrawable(Context context) {
        this(context == null
                ? Resources.getSystem().getDisplayMetrics().density
                : context.getResources().getDisplayMetrics().density);
    }

    public InputUnderlineDrawable(Context context, AttributeSet attrs) {
        this(context);
    }

    private InputUnderlineDrawable(float density) {
        paint.setStyle(Paint.Style.FILL);
        thickness = Math.max(1f, 2f * density);
    }

    @Override
    public void inflate(Resources resources, XmlPullParser parser, AttributeSet attrs,
                        Resources.Theme theme) {
        if (resources != null) {
            thickness = Math.max(1f, 2f * resources.getDisplayMetrics().density);
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        float bottom = bounds.bottom;
        float top = Math.max(bounds.top, bottom - thickness);
        paint.setShader(new LinearGradient(0f, top, 0f, bottom,
                new int[]{EDGE_TOP, EDGE_MID, EDGE_BOTTOM},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(bounds.left, top, bounds.right, bottom, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
