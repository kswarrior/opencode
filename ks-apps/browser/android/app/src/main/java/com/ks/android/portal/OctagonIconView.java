package com.ks.android.portal;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.List;

/**
 * ImageView that clips its artwork into an octagon framed by a red border.
 * Regular octagons have eight equal sides; elongated octagons have horizontal
 * top and bottom sides three times as long as each of the other six sides.
 */
public class OctagonIconView extends ImageView {
    private static final int EDGE_TOP = 0xFFFF1F1F;
    private static final int EDGE_MID = 0xFFB40000;
    private static final int EDGE_BOTTOM = 0xFF3D0000;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path borderPath = new Path();
    private final Path chevronPath = new Path();
    private final Path checkPath = new Path();
    private final RectF bounds = new RectF();
    private final RectF borderBounds = new RectF();
    private final RectF shapeBounds = new RectF();
    private boolean longHorizontalSides;
    private boolean fillWidth;
    private float cornerScale = 1f;
    private boolean checked;
    private boolean destructive;
    private boolean trailingChevron;
    private boolean artwork;
    private boolean frameHidden;
    private boolean borderHidden;
    private int[] customFillColors;
    private int customContentColor;
    private int contentColor;
    private String label = "";

    public OctagonIconView(Context context) {
        super(context);
        init(null);
    }

    public OctagonIconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(attrs);
    }

    public OctagonIconView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(attrs);
    }

    private void init(AttributeSet attrs) {
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeJoin(Paint.Join.MITER);
        pressPaint.setColor(0x33FFFFFF);
        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setStrokeJoin(Paint.Join.ROUND);
        chevronPaint.setStrokeWidth(1.6f * getResources().getDisplayMetrics().density);
        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        checkFillPaint.setStyle(Paint.Style.FILL);
        checkStrokePaint.setStyle(Paint.Style.STROKE);
        checkStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        checkStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        contentColor = getResources().getColor(R.color.ks_text);
        if (attrs != null) {
            TypedArray array = getContext().obtainStyledAttributes(attrs,
                    new int[]{android.R.attr.text});
            CharSequence text = array.getText(0);
            if (text != null) {
                label = text.toString();
            }
            array.recycle();
        }
        updateStatePaints();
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

    public void setFillWidth(boolean fillWidth) {
        if (this.fillWidth == fillWidth) {
            return;
        }
        this.fillWidth = fillWidth;
        if (getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        }
        invalidate();
    }

    /**
     * Scales the four diagonal corner sides of an elongated octagon. Values
     * below 1 shorten the corners and lengthen the horizontal and vertical sides.
     */
    public void setCornerScale(float cornerScale) {
        float clamped = Math.max(0.1f, Math.min(1f, cornerScale));
        if (this.cornerScale == clamped) {
            return;
        }
        this.cornerScale = clamped;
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

    public void setChecked(boolean checked) {
        if (this.checked == checked) {
            return;
        }
        this.checked = checked;
        if (getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        } else {
            updateStatePaints();
        }
        invalidate();
    }

    public boolean isChecked() {
        return checked;
    }

    public void setDestructive(boolean destructive) {
        if (this.destructive == destructive) {
            return;
        }
        this.destructive = destructive;
        if (getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        } else {
            updateStatePaints();
        }
        invalidate();
    }

    public void setTrailingChevron(boolean trailingChevron) {
        if (this.trailingChevron == trailingChevron) {
            return;
        }
        this.trailingChevron = trailingChevron;
        invalidate();
    }

    /**
     * Preserves the drawable's own colors for app icons, thumbnails, and
     * favicons instead of tinting it with the button content color.
     */
    public void setArtwork(boolean artwork) {
        if (this.artwork == artwork) {
            return;
        }
        this.artwork = artwork;
        invalidate();
    }

    void setFrameHidden(boolean frameHidden) {
        if (this.frameHidden == frameHidden) {
            return;
        }
        this.frameHidden = frameHidden;
        invalidate();
    }

    public void setBorderHidden(boolean borderHidden) {
        if (this.borderHidden == borderHidden) {
            return;
        }
        this.borderHidden = borderHidden;
        invalidate();
    }

    /**
     * Replaces the default dark glass fill with a custom gradient. Colors are
     * ordered from the bottom-left to the top-right of the octagon.
     */
    public void setFillColors(int... colors) {
        customFillColors = colors == null || colors.length == 0 ? null : colors.clone();
        if (bounds.width() > 0f && bounds.height() > 0f) {
            updateStatePaints();
        }
        invalidate();
    }

    public void setContentColor(int color) {
        if (customContentColor == color) {
            return;
        }
        customContentColor = color;
        if (bounds.width() > 0f && bounds.height() > 0f) {
            updateStatePaints();
        }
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

    private void updateStatePaints() {
        float density = getResources().getDisplayMetrics().density;
        int fillStart;
        int fillCenter;
        int fillEnd;
        int borderColor;
        float borderWidth;
        if (destructive) {
            fillStart = 0xCC3B1E23;
            fillCenter = 0xBD25161A;
            fillEnd = 0xBD160F11;
            borderColor = getResources().getColor(R.color.ks_red_soft);
            borderWidth = 2.2f * density;
            contentColor = checked
                    ? getResources().getColor(R.color.ks_text)
                    : getResources().getColor(R.color.ks_red_soft);
        } else if (checked) {
            fillStart = 0xE63F2629;
            fillCenter = 0xD9261A1D;
            fillEnd = 0xD9171215;
            borderColor = getResources().getColor(R.color.ks_text);
            borderWidth = 2.4f * density;
            contentColor = getResources().getColor(R.color.ks_text);
        } else {
            fillStart = 0xCC2A2E37;
            fillCenter = 0xBD1A1D24;
            fillEnd = 0xBD101216;
            borderColor = getResources().getColor(R.color.ks_red);
            borderWidth = 2f * density;
            contentColor = getResources().getColor(R.color.ks_text);
        }
        if (customContentColor != 0) {
            contentColor = customContentColor;
        }
        borderPaint.setColor(borderColor);
        if ((destructive || !checked) && bounds.width() > 0f && bounds.height() > 0f) {
            borderPaint.setShader(new LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                    new int[]{EDGE_TOP, EDGE_MID, EDGE_BOTTOM},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        } else {
            borderPaint.setShader(null);
        }
        borderPaint.setStrokeWidth(borderWidth);
        labelPaint.setColor(contentColor);
        chevronPaint.setColor(contentColor);
        checkFillPaint.setColor(checked && !destructive
                ? getResources().getColor(R.color.ks_text)
                : getResources().getColor(R.color.ks_red_soft));
        checkStrokePaint.setColor(checked && !destructive
                ? getResources().getColor(R.color.ks_on_danger)
                : getResources().getColor(R.color.ks_text));
        checkStrokePaint.setStrokeWidth(1.8f * density);
        if (bounds.width() > 0f && bounds.height() > 0f) {
            fillPaint.setShader(customFillColors != null
                    ? buildCustomFillShader()
                    : new LinearGradient(bounds.left, bounds.top,
                            bounds.right, bounds.bottom,
                            new int[]{fillStart, fillCenter, fillEnd},
                            null, Shader.TileMode.CLAMP));
        }
    }

    private Shader buildCustomFillShader() {
        int count = customFillColors.length;
        if (count == 1) {
            int color = customFillColors[0];
            return new LinearGradient(bounds.left, bounds.bottom, bounds.right, bounds.top,
                    color, color, Shader.TileMode.CLAMP);
        }
        float[] positions = new float[count];
        for (int i = 0; i < count; i++) {
            positions[i] = i / (float) (count - 1);
        }
        return new LinearGradient(bounds.left, bounds.bottom, bounds.right, bounds.top,
                customFillColors, positions, Shader.TileMode.CLAMP);
    }

    private void rebuildGeometry(int width, int height) {
        if (width <= 0 || height <= 0) {
            clipPath.reset();
            borderPath.reset();
            return;
        }
        bounds.set(0f, 0f, width, height);
        buildOctagon(clipPath, bounds);
        updateStatePaints();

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
            buildElongatedOctagon(path, rect, fillWidth, cornerScale);
        } else {
            buildEqualOctagon(path, rect);
        }
    }

    private static void buildElongatedOctagon(Path path, RectF rect, boolean fillWidth,
                                              float cornerScale) {
        float width = rect.width();
        float height = rect.height();
        if (width <= 0f || height <= 0f) {
            path.reset();
            return;
        }
        float root2 = (float) Math.sqrt(2.0);
        float side = height / (1f + root2);
        float left;
        float right;
        float top;
        float bottom;
        if (fillWidth) {
            side = Math.min(side, width * root2 / 2f);
            left = rect.left;
            right = rect.right;
            top = rect.top;
            bottom = rect.bottom;
        } else {
            // Top and bottom are 3s; the other six sides (left, right and four
            // diagonals) are s. Width = s * (3 + sqrt(2)), height = s * (1 + sqrt(2)).
            side = Math.min(width / (3f + root2), side);
            float shapeWidth = side * (3f + root2);
            float shapeHeight = side * (1f + root2);
            left = rect.left + (width - shapeWidth) / 2f;
            right = left + shapeWidth;
            top = rect.top + (height - shapeHeight) / 2f;
            bottom = top + shapeHeight;
        }
        float cut = side / root2 * cornerScale;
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

    private void computeShapeBounds(RectF out) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) {
            out.setEmpty();
            return;
        }
        if (longHorizontalSides) {
            if (fillWidth) {
                out.set(0f, 0f, width, height);
            } else {
                float root2 = (float) Math.sqrt(2.0);
                float side = Math.min(width / (3f + root2), height / (1f + root2));
                float shapeWidth = side * (3f + root2);
                float shapeHeight = side * (1f + root2);
                float left = (width - shapeWidth) / 2f;
                float top = (height - shapeHeight) / 2f;
                out.set(left, top, left + shapeWidth, top + shapeHeight);
            }
        } else {
            float size = Math.min(width, height);
            float left = (width - size) / 2f;
            float top = (height - size) / 2f;
            out.set(left, top, left + size, top + size);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (clipPath.isEmpty() && getWidth() > 0 && getHeight() > 0) {
            rebuildGeometry(getWidth(), getHeight());
        }
        Drawable drawable = getDrawable();
        if (drawable != null) {
            ColorFilter filter = getColorFilter();
            if (artwork) {
                drawable.mutate().setColorFilter(null);
            } else if (filter != null) {
                drawable.mutate().setColorFilter(filter);
            } else {
                drawable.mutate().setColorFilter(contentColor, PorterDuff.Mode.SRC_IN);
            }
        }
        if (frameHidden) {
            super.onDraw(canvas);
            return;
        }
        canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRect(bounds, fillPaint);
        if (label.length() > 0) {
            drawLabelContent(canvas, drawable);
        } else {
            super.onDraw(canvas);
        }
        if (isPressed()) {
            canvas.drawRect(bounds, pressPaint);
        }
        canvas.restore();
        if (!borderHidden && !borderPath.isEmpty()) {
            canvas.drawPath(borderPath, borderPaint);
        }
        if (checked) {
            drawCheckBadge(canvas);
        }
    }

    private void drawCheckBadge(Canvas canvas) {
        computeShapeBounds(shapeBounds);
        if (shapeBounds.isEmpty()) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        float radius = 5.8f * density;
        float centerX = shapeBounds.right - 12f * density;
        float centerY = shapeBounds.top + 10f * density;
        canvas.drawCircle(centerX, centerY, radius, checkFillPaint);
        checkPath.reset();
        checkPath.moveTo(centerX - radius * 0.48f, centerY + radius * 0.02f);
        checkPath.lineTo(centerX - radius * 0.12f, centerY + radius * 0.36f);
        checkPath.lineTo(centerX + radius * 0.52f, centerY - radius * 0.34f);
        canvas.drawPath(checkPath, checkStrokePaint);
    }

    private void drawLabelContent(Canvas canvas, Drawable icon) {
        float density = getResources().getDisplayMetrics().density;
        float scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        float width = getWidth();
        float height = getHeight();
        float centerY = height / 2f;
        computeShapeBounds(shapeBounds);
        float shapeLeft = shapeBounds.left;
        float shapeWidth = shapeBounds.width();
        float horizontalInset = 6f * density;
        float iconSize = 17f * density;
        float gap = 4f * density;
        float chevronSize = 7f * density;
        float chevronGap = 3f * density;
        float reserved = (icon != null ? iconSize + gap : 0f)
                + (trailingChevron ? chevronSize + chevronGap : 0f);
        float maxTextWidth = Math.max(0f,
                shapeWidth - horizontalInset * 2f - reserved);

        float preferredSize = 11f * scaledDensity;
        float minSize = 8.5f * scaledDensity;
        float chosenSize = preferredSize;
        List<String> chosenLines = null;
        for (float size = preferredSize; size >= minSize - 0.01f; size -= 0.5f * scaledDensity) {
            labelPaint.setTextSize(size);
            boolean[] fits = new boolean[1];
            List<String> lines = wrapLabel(label, labelPaint, maxTextWidth, 2, fits);
            chosenLines = lines;
            chosenSize = size;
            if (fits[0]) {
                break;
            }
        }
        if (chosenLines == null || chosenLines.isEmpty()) {
            chosenLines = new ArrayList<String>();
            chosenLines.add(label);
        }
        labelPaint.setTextSize(chosenSize);
        float maxLineWidth = 0f;
        for (String line : chosenLines) {
            maxLineWidth = Math.max(maxLineWidth, labelPaint.measureText(line));
        }
        float contentWidth = maxLineWidth + reserved;
        float contentLeft = shapeLeft + (shapeWidth - contentWidth) / 2f;
        if (icon != null) {
            icon.setBounds(Math.round(contentLeft),
                    Math.round(centerY - iconSize / 2f),
                    Math.round(contentLeft + iconSize),
                    Math.round(centerY + iconSize / 2f));
            icon.draw(canvas);
            contentLeft += iconSize + gap;
        }
        float textCenterX = contentLeft + maxLineWidth / 2f;
        Paint.FontMetrics metrics = labelPaint.getFontMetrics();
        float lineHeight = chosenSize * 1.08f;
        float blockHeight = lineHeight * chosenLines.size();
        float blockTop = centerY - blockHeight / 2f;
        for (int i = 0; i < chosenLines.size(); i++) {
            float baseline = blockTop + i * lineHeight
                    + (lineHeight - (metrics.descent - metrics.ascent)) / 2f
                    - metrics.ascent;
            canvas.drawText(chosenLines.get(i), textCenterX, baseline, labelPaint);
        }
        if (trailingChevron) {
            float chevronLeft = contentLeft + maxLineWidth + chevronGap;
            float halfHeight = chevronSize * 0.5f;
            chevronPath.reset();
            chevronPath.moveTo(chevronLeft, centerY - halfHeight);
            chevronPath.lineTo(chevronLeft + chevronSize * 0.58f, centerY);
            chevronPath.lineTo(chevronLeft, centerY + halfHeight);
            canvas.drawPath(chevronPath, chevronPaint);
        }
    }

    private static List<String> wrapLabel(String text, TextPaint paint, float maxWidth,
                                          int maxLines, boolean[] fitsOut) {
        fitsOut[0] = true;
        List<String> all = new ArrayList<String>();
        String safe = text == null ? "" : text.replace('\r', ' ').trim();
        if (safe.isEmpty()) {
            all.add("");
            return all;
        }
        if (maxWidth <= 0f) {
            fitsOut[0] = false;
            all.add(safe);
            return all;
        }
        String[] paragraphs = safe.split("\n", -1);
        for (String rawParagraph : paragraphs) {
            String paragraph = rawParagraph.trim();
            if (paragraph.isEmpty()) {
                continue;
            }
            String[] words = paragraph.split("\\s+");
            StringBuilder line = new StringBuilder();
            for (String word : words) {
                if (word.isEmpty()) {
                    continue;
                }
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (line.length() == 0 || paint.measureText(candidate) <= maxWidth) {
                    line.setLength(0);
                    line.append(candidate);
                } else {
                    all.add(line.toString());
                    line.setLength(0);
                    line.append(word);
                }
            }
            if (line.length() > 0) {
                all.add(line.toString());
            }
        }
        if (all.isEmpty()) {
            all.add("");
        }
        boolean truncated = all.size() > maxLines;
        int count = Math.min(all.size(), maxLines);
        List<String> result = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            String line = all.get(i);
            String pending = (truncated && i == count - 1) ? line + "…" : line;
            CharSequence fitted = TextUtils.ellipsize(pending, paint, maxWidth,
                    TextUtils.TruncateAt.END);
            String fittedText = fitted.toString();
            if (!fittedText.equals(line)) {
                fitsOut[0] = false;
            } else if (truncated && i == count - 1) {
                fitsOut[0] = false;
            }
            result.add(fittedText);
        }
        return result;
    }
}
