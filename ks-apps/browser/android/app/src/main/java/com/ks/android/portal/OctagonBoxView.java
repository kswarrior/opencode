package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Regular eight-sided outline with the same red gradient as the settings-row
 * accent edge. Used as the selected indicator on search engine rows.
 */
public class OctagonBoxView extends View {
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path boxPath = new Path();
    private final RectF boxBounds = new RectF();
    private Shader checkedShader;
    private int uncheckedColor;

    public OctagonBoxView(Context context) {
        super(context);
        init();
    }

    public OctagonBoxView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public OctagonBoxView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeJoin(Paint.Join.MITER);
        borderPaint.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
        uncheckedColor = getResources().getColor(R.color.ks_dim);
    }

    public void setChecked(boolean checked) {
        setSelected(checked);
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
        }
        invalidate();
    }

    public boolean isChecked() {
        return isSelected();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        rebuildGeometry(width, height);
    }

    private void rebuildGeometry(int width, int height) {
        boxPath.reset();
        if (width <= 0 || height <= 0) {
            return;
        }
        float left = getPaddingLeft();
        float top = getPaddingTop();
        float right = width - getPaddingRight();
        float bottom = height - getPaddingBottom();
        float available = Math.min(right - left, bottom - top);
        if (available <= 0f) {
            return;
        }
        float stroke = borderPaint.getStrokeWidth();
        float size = Math.max(0f, available - stroke);
        float centerX = (left + right) / 2f;
        float centerY = (top + bottom) / 2f;
        float half = size / 2f;
        float x0 = centerX - half;
        float x1 = centerX + half;
        float y0 = centerY - half;
        float y1 = centerY + half;
        float cut = size * (1f - 1f / (float) Math.sqrt(2.0));
        boxPath.moveTo(x0 + cut, y0);
        boxPath.lineTo(x1 - cut, y0);
        boxPath.lineTo(x1, y0 + cut);
        boxPath.lineTo(x1, y1 - cut);
        boxPath.lineTo(x1 - cut, y1);
        boxPath.lineTo(x0 + cut, y1);
        boxPath.lineTo(x0, y1 - cut);
        boxPath.lineTo(x0, y0 + cut);
        boxPath.close();
        boxBounds.set(x0, y0, x1, y1);
        checkedShader = new LinearGradient(0f, y0, 0f, y1,
                new int[]{0xFFFF1F1F, 0xFFB40000, 0xFF3D0000},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!boxPath.isEmpty()) {
            if (isSelected()) {
                borderPaint.setShader(checkedShader);
            } else {
                borderPaint.setShader(null);
                borderPaint.setColor(uncheckedColor);
            }
            canvas.drawPath(boxPath, borderPaint);
        }
    }
}
