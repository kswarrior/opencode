package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * ImageView that clips its artwork into an octagon framed by a red border.
 * Regular octagons have eight equal sides; elongated octagons have horizontal
 * top and bottom sides three times as long as each of the other six sides.
 */
public class OctagonIconView extends ImageView {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path borderPath = new Path();
    private final RectF bounds = new RectF();
    private final RectF borderBounds = new RectF();
    private boolean longHorizontalSides;
    private String label = "";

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
        labelPaint.setColor(getResources().getColor(R.color.ks_text));
        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelPaint.setTextAlign(Paint.Align.LEFT);
        setClipToOutline(false);
    }

    public void setLongHorizontalSides(boolean longHorizontalSides) {
        if (this.longHorizontalSides == longHorizontalSides) {
            return;
        }
        this.longHorizontalSides = longHorizontalSides;
        if (getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        }
        invalidate();
    }

    public void setLabel(CharSequence label) {
        String next = label == null ? "" : label.toString();
        if (next.equals(this.label)) {
            return;
        }
        this.label = next;
        invalidate();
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
        buildOctagon(clipPath, bounds);
        fillPaint.setShader(new LinearGradient(bounds.left, bounds.top,
                bounds.right, bounds.bottom,
                new int[]{0xCC2A2E37, 0xBD1A1D24, 0xBD101216},
                null, Shader.TileMode.CLAMP));

        float stroke = borderPaint.getStrokeWidth();
        float inset = stroke / 2f + 0.5f;
        borderBounds.set(bounds.left + inset, bounds.top + inset,
                bounds.right - inset, bounds.bottom - inset);
        if (borderBounds.width() > 0f && borderBounds.height() > 0f) {
            buildOctagon(borderPath, borderBounds);
        } else {
            borderPath.reset();
        }
    }

    private void buildOctagon(Path path, RectF rect) {
        if (longHorizontalSides) {
            buildElongatedOctagon(path, rect);
        } else {
            buildEqualOctagon(path, rect);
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
        // Top and bottom are 3s; the other six sides (left, right and four
        // diagonals) are s. Width = s * (3 + sqrt(2)), height = s * (1 + sqrt(2)).
        float side = Math.min(width / (3f + root2), height / (1f + root2));
        float shapeWidth = side * (3f + root2);
        float shapeHeight = side * (1f + root2);
        float left = rect.left + (width - shapeWidth) / 2f;
        float right = left + shapeWidth;
        float top = rect.top + (height - shapeHeight) / 2f;
        float bottom = top + shapeHeight;
        float cut = side / root2;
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
        if (label.length() > 0) {
            drawLabelContent(canvas);
        } else {
            super.onDraw(canvas);
        }
        if (isPressed()) {
            canvas.drawRect(bounds, pressPaint);
        }
        canvas.restore();
        if (!borderPath.isEmpty()) {
            canvas.drawPath(borderPath, borderPaint);
        }
    }

    private void drawLabelContent(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        float scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        float width = getWidth();
        float height = getHeight();
        float root2 = (float) Math.sqrt(2.0);
        float shapeWidth = longHorizontalSides
                ? Math.min(width, height * (3f + root2) / (1f + root2))
                : Math.min(width, height);
        float shapeLeft = (width - shapeWidth) / 2f;
        float centerY = height / 2f;
        float horizontalInset = 6f * density;
        float iconSize = 17f * density;
        float gap = 4f * density;
        Drawable icon = getDrawable();
        float maxTextWidth = Math.max(0f,
                shapeWidth - horizontalInset * 2f - (icon != null ? iconSize + gap : 0f));
        float textSize = 11f * scaledDensity;
        labelPaint.setTextSize(textSize);
        float textWidth = labelPaint.measureText(label);
        if (textWidth > maxTextWidth && maxTextWidth > 0f) {
            textSize = Math.max(8f * scaledDensity, textSize * maxTextWidth / textWidth);
            labelPaint.setTextSize(textSize);
            textWidth = labelPaint.measureText(label);
        }
        float contentWidth = textWidth + (icon != null ? iconSize + gap : 0f);
        float contentLeft = shapeLeft + (shapeWidth - contentWidth) / 2f;
        if (icon != null) {
            icon.setBounds(Math.round(contentLeft),
                    Math.round(centerY - iconSize / 2f),
                    Math.round(contentLeft + iconSize),
                    Math.round(centerY + iconSize / 2f));
            icon.draw(canvas);
            contentLeft += iconSize + gap;
        }
        Paint.FontMetrics metrics = labelPaint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(label, contentLeft, baseline, labelPaint);
    }
}
