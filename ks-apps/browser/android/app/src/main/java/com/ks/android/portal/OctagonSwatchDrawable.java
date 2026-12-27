package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Regular octagon color swatch. Selected swatches show red borders on the
 * left and right vertical sides.
 */
final class OctagonSwatchDrawable extends Drawable {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF shape = new RectF();
    private final RectF bounds = new RectF();
    private final float density;
    private final int borderColor;
    private final int selectedColor;
    private int color;
    private boolean selected;

    OctagonSwatchDrawable(Context context, int color, boolean selected) {
        this.density = context.getResources().getDisplayMetrics().density;
        this.borderColor = context.getResources().getColor(R.color.ks_border);
        this.selectedColor = context.getResources().getColor(R.color.ks_red);
        this.color = color;
        this.selected = selected;
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeJoin(Paint.Join.MITER);
        strokePaint.setStrokeWidth(Math.max(1f, density));
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeCap(Paint.Cap.BUTT);
    }

    void setColor(int color) {
        if (this.color == color) {
            return;
        }
        this.color = color;
        invalidateSelf();
    }

    void setSelected(boolean selected) {
        if (this.selected == selected) {
            return;
        }
        this.selected = selected;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect rect = getBounds();
        if (rect.isEmpty()) {
            return;
        }
        float width = rect.width();
        float height = rect.height();
        float size = Math.min(width, height);
        float left = rect.left + (width - size) / 2f;
        float top = rect.top + (height - size) / 2f;
        float right = left + size;
        float bottom = top + size;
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

        fillPaint.setColor(color);
        canvas.drawPath(path, fillPaint);

        strokePaint.setColor(borderColor);
        canvas.drawPath(path, strokePaint);

        if (selected) {
            edgePaint.setColor(selectedColor);
            edgePaint.setStrokeWidth(Math.max(2.5f * density, size * 0.08f));
            canvas.drawLine(left, top + cut, left, bottom - cut, edgePaint);
            canvas.drawLine(right, top + cut, right, bottom - cut, edgePaint);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        fillPaint.setAlpha(alpha);
        strokePaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        strokePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
