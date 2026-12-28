package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.widget.LinearLayout;

/**
 * Horizontal group of icon buttons drawn as one connected card with shared
 * border and dividers, matching the About/Update card on the home portal.
 */
final class ConnectedIconGroup extends LinearLayout {
    private static final int EDGE_TOP = 0xFFFF1F1F;
    private static final int EDGE_MID = 0xFFB40000;
    private static final int EDGE_BOTTOM = 0xFF3D0000;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path borderPath = new Path();
    private final RectF bounds = new RectF();
    private final RectF borderBounds = new RectF();

    ConnectedIconGroup(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeJoin(Paint.Join.MITER);
        borderPaint.setColor(context.getResources().getColor(R.color.ks_red));
        borderPaint.setStrokeWidth(2f * context.getResources().getDisplayMetrics().density);
        dividerPaint.setStyle(Paint.Style.STROKE);
        dividerPaint.setStrokeWidth(1f * context.getResources().getDisplayMetrics().density);
        dividerPaint.setColor(context.getResources().getColor(R.color.ks_red));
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
        buildElongatedOctagon(clipPath, bounds);
        fillPaint.setShader(new LinearGradient(bounds.left, bounds.top,
                bounds.right, bounds.bottom,
                new int[]{0xCC2A2E37, 0xBD1A1D24, 0xBD101216},
                null, Shader.TileMode.CLAMP));
        Shader edgeShader = new LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                new int[]{EDGE_TOP, EDGE_MID, EDGE_BOTTOM},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
        borderPaint.setShader(edgeShader);
        dividerPaint.setShader(edgeShader);
        float stroke = borderPaint.getStrokeWidth();
        float inset = stroke / 2f + 0.5f;
        borderBounds.set(inset, inset, width - inset, height - inset);
        if (borderBounds.width() > 0f && borderBounds.height() > 0f) {
            buildElongatedOctagon(borderPath, borderBounds);
        } else {
            borderPath.reset();
        }
    }

    private static void buildElongatedOctagon(Path path, RectF rect) {
        float width = rect.width();
        float height = rect.height();
        if (width <= 0f || height <= 0f) {
            path.reset();
            return;
        }
        float root2 = (float) Math.sqrt(2.0);
        float side = height / (1f + root2);
        side = Math.min(side, width * root2 / 2f);
        float cut = side / root2;
        float left = rect.left;
        float right = rect.right;
        float top = rect.top;
        float bottom = rect.bottom;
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
        super.onDraw(canvas);
        canvas.drawPath(clipPath, fillPaint);
        canvas.drawPath(borderPath, borderPaint);
        int count = getChildCount();
        if (count > 1) {
            float inset = 7f * getResources().getDisplayMetrics().density;
            float top = Math.min(inset, getHeight() / 2f);
            float bottom = Math.max(getHeight() - inset, getHeight() / 2f);
            for (int i = 1; i < count; i++) {
                float x = getWidth() * i / (float) count;
                canvas.drawLine(x, top, x, bottom, dividerPaint);
            }
        }
    }
}
