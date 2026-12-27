package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * ImageView that can highlight its left and right edges in red for the
 * selected color or custom SVG option.
 */
public final class EdgeBorderImageView extends ImageView {
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF bounds = new RectF();
    private boolean edgeHighlighted;

    public EdgeBorderImageView(Context context) {
        super(context);
        init();
    }

    public EdgeBorderImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public EdgeBorderImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        edgePaint.setStyle(Paint.Style.FILL);
        edgePaint.setColor(getResources().getColor(R.color.ks_red));
    }

    void setEdgeHighlighted(boolean highlighted) {
        if (edgeHighlighted == highlighted) {
            return;
        }
        edgeHighlighted = highlighted;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!isSelected() && !edgeHighlighted) {
            return;
        }
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        float radius = Math.min(InnerPageStyleStore.getControlRadius(getContext()) * density,
                Math.min(width, height) / 2f);
        bounds.set(0f, 0f, width, height);
        clipPath.reset();
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clipPath);
        float edge = Math.max(2.5f * density, 2f);
        canvas.drawRect(0f, 0f, edge, height, edgePaint);
        canvas.drawRect(width - edge, 0f, width, height, edgePaint);
        canvas.restoreToCount(save);
    }
}
