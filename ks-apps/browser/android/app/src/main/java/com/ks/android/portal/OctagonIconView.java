package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * ImageView that clips its artwork into a regular octagon (eight equal sides)
 * framed by a red border.
 */
public class OctagonIconView extends ImageView {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path borderPath = new Path();
    private final RectF bounds = new RectF();
    private final RectF borderBounds = new RectF();

    public OctagonIconView(Context context) {
        super(context);
        init();
    }

    public OctagonIconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public OctagonIconView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeJoin(Paint.Join.MITER);
        borderPaint.setColor(getResources().getColor(R.color.ks_red));
        borderPaint.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
        pressPaint.setColor(0x33FFFFFF);
        setClipToOutline(false);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        rebuildGeometry(width, height);
    }

    private void rebuildGeometry(int width, int height) {
        if (width <= 0 || height <= 0) {
            clipPath.reset();
            borderPath.reset();
            return;
        }
        bounds.set(0f, 0f, width, height);
        buildEqualOctagon(clipPath, bounds);
        fillPaint.setShader(new LinearGradient(bounds.left, bounds.top,
                bounds.right, bounds.bottom,
                new int[]{0xCC2A2E37, 0xBD1A1D24, 0xBD101216},
                null, Shader.TileMode.CLAMP));

        float stroke = borderPaint.getStrokeWidth();
        float inset = stroke / 2f + 0.5f;
        borderBounds.set(bounds.left + inset, bounds.top + inset,
                bounds.right - inset, bounds.bottom - inset);
        if (borderBounds.width() > 0f && borderBounds.height() > 0f) {
            buildEqualOctagon(borderPath, borderBounds);
        } else {
            borderPath.reset();
        }
    }

    private static void buildEqualOctagon(Path path, RectF rect) {
        float size = Math.min(rect.width(), rect.height());
        float centerX = rect.centerX();
        float centerY = rect.centerY();
        float half = size / 2f;
        float left = centerX - half;
        float top = centerY - half;
        float right = centerX + half;
        float bottom = centerY + half;
        // For a square of side s, cut = s / (2 + sqrt(2)) makes all 8 sides equal.
        float cut = size * (1f - 1f / (float) Math.sqrt(2.0));
        path.reset();
        path.moveTo(left + cut, top);
        path.lineTo(right - cut, top);
        path.lineTo(right, top + cut);
        path.lineTo(right, bottom - cut);
        path.lineTo(right - cut, bottom);
        path.lineTo(left + cut, bottom);
        path.lineTo(left, bottom - cut);
        path.lineTo(left, top + cut);
        path.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (clipPath.isEmpty() && getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        }
        canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRect(bounds, fillPaint);
        super.onDraw(canvas);
        if (isPressed()) {
            canvas.drawRect(bounds, pressPaint);
        }
        canvas.restore();
        if (!borderPath.isEmpty()) {
            canvas.drawPath(borderPath, borderPaint);
        }
    }
}
