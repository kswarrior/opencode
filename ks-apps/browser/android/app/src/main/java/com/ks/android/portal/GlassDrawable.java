package com.ks.android.portal;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Rounded glass surface: translucent diagonal base gradient, frosted white tint,
 * top gloss sheen and a luminous border. Works from API 21 up without any
 * third-party dependencies.
 */
final class GlassDrawable extends Drawable {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint leftEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF strokeRect = new RectF();
    private final Path clipPath = new Path();
    private final Path strokePath = new Path();
    private final float[] radii = new float[8];

    private final int baseColor;
    private final int strokeColor;
    private final float radiusPx;
    private final int opacityPercent;
    private final int tintPercent;
    private final int sheenPercent;
    private final float strokeWidthPx;
    private final boolean borders;
    private final boolean bottomCornersOnly;
    private final boolean oval;
    private final boolean dashed;
    private final float dashPx;
    private final float gapPx;
    private final float leftEdgeWidthPx;
    private final float bottomEdgeWidthPx;
    private final float cutCornerPx;
    private final boolean accentBorder;

    private int alpha = 255;
    private boolean shadersReady;

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders) {
        this(baseColor, strokeColor, radiusPx, opacityPercent, tintPercent, sheenPercent,
                strokeWidthPx, borders, false, false, false, 0f, 0f, 0f);
    }

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders,
                  boolean bottomCornersOnly, boolean oval, boolean dashed,
                  float dashPx, float gapPx) {
        this(baseColor, strokeColor, radiusPx, opacityPercent, tintPercent, sheenPercent,
                strokeWidthPx, borders, bottomCornersOnly, oval, dashed, dashPx, gapPx, 0f);
    }

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders,
                  boolean bottomCornersOnly, boolean oval, boolean dashed,
                  float dashPx, float gapPx, float leftEdgeWidthPx) {
        this(baseColor, strokeColor, radiusPx, opacityPercent, tintPercent, sheenPercent,
                strokeWidthPx, borders, bottomCornersOnly, oval, dashed, dashPx, gapPx,
                leftEdgeWidthPx, 0f);
    }

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders,
                  boolean bottomCornersOnly, boolean oval, boolean dashed,
                  float dashPx, float gapPx, float leftEdgeWidthPx,
                  float bottomEdgeWidthPx) {
        this(baseColor, strokeColor, radiusPx, opacityPercent, tintPercent, sheenPercent,
                strokeWidthPx, borders, bottomCornersOnly, oval, dashed, dashPx, gapPx,
                leftEdgeWidthPx, bottomEdgeWidthPx, 0f, false);
    }

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders,
                  boolean bottomCornersOnly, boolean oval, boolean dashed,
                  float dashPx, float gapPx, float leftEdgeWidthPx,
                  float bottomEdgeWidthPx, float cutCornerPx) {
        this(baseColor, strokeColor, radiusPx, opacityPercent, tintPercent, sheenPercent,
                strokeWidthPx, borders, bottomCornersOnly, oval, dashed, dashPx, gapPx,
                leftEdgeWidthPx, bottomEdgeWidthPx, cutCornerPx, false);
    }

    GlassDrawable(int baseColor, int strokeColor, float radiusPx, int opacityPercent,
                  int tintPercent, int sheenPercent, float strokeWidthPx, boolean borders,
                  boolean bottomCornersOnly, boolean oval, boolean dashed,
                  float dashPx, float gapPx, float leftEdgeWidthPx,
                  float bottomEdgeWidthPx, float cutCornerPx, boolean accentBorder) {
        this.baseColor = baseColor;
        this.strokeColor = strokeColor;
        this.radiusPx = Math.max(0f, radiusPx);
        this.opacityPercent = Math.max(0, Math.min(100, opacityPercent));
        this.tintPercent = Math.max(0, Math.min(100, tintPercent));
        this.sheenPercent = Math.max(0, Math.min(100, sheenPercent));
        this.strokeWidthPx = Math.max(0f, strokeWidthPx);
        this.borders = borders;
        this.bottomCornersOnly = bottomCornersOnly;
        this.oval = oval;
        this.dashed = dashed;
        this.dashPx = Math.max(1f, dashPx);
        this.gapPx = Math.max(1f, gapPx);
        this.leftEdgeWidthPx = Math.max(0f, leftEdgeWidthPx);
        this.bottomEdgeWidthPx = Math.max(0f, bottomEdgeWidthPx);
        this.cutCornerPx = Math.max(0f, cutCornerPx);
        this.accentBorder = accentBorder;
        fillPaint.setStyle(Paint.Style.FILL);
        tintPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(this.strokeWidthPx);
        leftEdgePaint.setStyle(Paint.Style.FILL);
        bottomEdgePaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        shadersReady = false;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        if (rect.left != b.left || rect.top != b.top
                || rect.right != b.right || rect.bottom != b.bottom) {
            rect.set(b);
            shadersReady = false;
        }
        ensureShaders();
        if (rect.width() <= 0f || rect.height() <= 0f) {
            return;
        }
        canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRect(rect, fillPaint);
        if (tintPaint.getShader() != null) {
            canvas.drawRect(rect, tintPaint);
        }
        if (sheenPaint.getShader() != null) {
            canvas.drawRect(rect, sheenPaint);
        }
        canvas.restore();
        if (borderPaint.getShader() != null && strokeWidthPx > 0f) {
            canvas.drawPath(strokePath, borderPaint);
        }
        if (leftEdgeWidthPx > 0f && leftEdgePaint.getShader() != null) {
            canvas.save();
            canvas.clipPath(clipPath);
            canvas.drawRect(rect.left, rect.top, rect.left + leftEdgeWidthPx, rect.bottom,
                    leftEdgePaint);
            canvas.restore();
        }
        if (bottomEdgeWidthPx > 0f && bottomEdgePaint.getShader() != null) {
            canvas.save();
            canvas.clipPath(clipPath);
            canvas.drawRect(rect.left, rect.bottom - bottomEdgeWidthPx, rect.right, rect.bottom,
                    bottomEdgePaint);
            canvas.restore();
        }
    }

    private void ensureShaders() {
        if (shadersReady) {
            return;
        }
        float w = rect.width();
        float h = rect.height();
        if (w <= 0f || h <= 0f) {
            return;
        }
        shadersReady = true;
        buildGeometry(w, h);

        float alphaFactor = alpha / 255f;
        float baseAlpha = (Color.alpha(baseColor) / 255f)
                * (opacityPercent / 100f) * alphaFactor;
        int fill = withAlpha(baseColor, baseAlpha);
        float sheen = sheenPercent / 100f;
        float tint = tintPercent / 100f;
        int top = blend(fill, withAlpha(0xFFFFFFFF, baseAlpha), 0.09f + 0.06f * sheen);
        int bottom = blend(fill, withAlpha(0xFF000000, baseAlpha), 0.14f);
        fillPaint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                new int[]{top, fill, bottom}, new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));

        float topTint = Math.min(1f, tint * 0.62f + sheen * 0.16f) * alphaFactor;
        float midTint = tint * 0.34f * alphaFactor;
        float bottomTint = tint * 0.14f * alphaFactor;
        tintPaint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                new int[]{withAlpha(0xFFFFFFFF, topTint),
                        withAlpha(0xFFFFFFFF, midTint),
                        withAlpha(0xFFFFFFFF, bottomTint)},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));

        float sheenHeight = Math.min(h * 0.52f, Math.max(strokeWidthPx * 15f, h * 0.2f));
        float sheenAlpha = Math.min(0.62f, sheen * 0.3f) * alphaFactor;
        if (sheenAlpha > 0.001f && sheenHeight > 0.5f) {
            sheenPaint.setShader(new LinearGradient(0f, rect.top, 0f, rect.top + sheenHeight,
                    new int[]{withAlpha(0xFFFFFFFF, sheenAlpha),
                            withAlpha(0xFFFFFFFF, 0f)},
                    null, Shader.TileMode.CLAMP));
        } else {
            sheenPaint.setShader(null);
        }

        if (borders && strokeColor != 0 && strokeWidthPx > 0f) {
            if (accentBorder) {
                borderPaint.setShader(new LinearGradient(0f, rect.top, 0f, rect.bottom,
                        new int[]{
                                withAlpha(0xFFFF1F1F, alphaFactor),
                                withAlpha(0xFFB40000, alphaFactor),
                                withAlpha(0xFF3D0000, alphaFactor)},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            } else {
                float baseStrokeAlpha = Color.alpha(strokeColor) / 255f;
                float topStrokeAlpha = Math.min(1f,
                        baseStrokeAlpha * (1.05f + sheen * 1.15f)) * alphaFactor;
                float bottomStrokeAlpha = Math.min(1f,
                        baseStrokeAlpha * (0.68f + sheen * 0.32f)) * alphaFactor;
                int topStroke = blend(withAlpha(strokeColor, topStrokeAlpha),
                        withAlpha(0xFFFFFFFF, topStrokeAlpha), 0.22f * sheen);
                int bottomStroke = withAlpha(strokeColor, bottomStrokeAlpha);
                borderPaint.setShader(new LinearGradient(rect.left, rect.top,
                        rect.right, rect.bottom, new int[]{topStroke, bottomStroke},
                        null, Shader.TileMode.CLAMP));
            }
            if (dashed) {
                borderPaint.setPathEffect(new DashPathEffect(
                        new float[]{dashPx, gapPx}, 0f));
            } else {
                borderPaint.setPathEffect(null);
            }
        } else {
            borderPaint.setShader(null);
        }

        if (leftEdgeWidthPx > 0f) {
            leftEdgePaint.setShader(new LinearGradient(0f, rect.top, 0f, rect.bottom,
                    new int[]{
                            withAlpha(0xFFFF1F1F, alphaFactor),
                            withAlpha(0xFFB40000, alphaFactor),
                            withAlpha(0xFF3D0000, alphaFactor)},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        } else {
            leftEdgePaint.setShader(null);
        }

        if (bottomEdgeWidthPx > 0f) {
            bottomEdgePaint.setShader(new LinearGradient(rect.left, 0f, rect.right, 0f,
                    new int[]{
                            withAlpha(0xFFFF1F1F, alphaFactor),
                            withAlpha(0xFFB40000, alphaFactor),
                            withAlpha(0xFF3D0000, alphaFactor)},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        } else {
            bottomEdgePaint.setShader(null);
        }
    }

    private void buildGeometry(float w, float h) {
        clipPath.reset();
        if (oval) {
            clipPath.addOval(rect, Path.Direction.CW);
        } else if (cutCornerPx > 0f) {
            addChamferPath(clipPath, rect, cutCornerPx);
        } else {
            fillRadii(radii, rect, bottomCornersOnly);
            clipPath.addRoundRect(rect, radii, Path.Direction.CW);
        }

        float strokeInset = (borders && strokeColor != 0 && strokeWidthPx > 0f)
                ? strokeWidthPx / 2f : 0f;
        strokeRect.set(rect.left + strokeInset, rect.top + strokeInset,
                rect.right - strokeInset, rect.bottom - strokeInset);
        strokePath.reset();
        if (oval) {
            strokePath.addOval(strokeRect, Path.Direction.CW);
        } else if (cutCornerPx > 0f) {
            float insetCut = Math.max(0f,
                    cutCornerPx - strokeInset * (2f - 1.41421356f));
            addChamferPath(strokePath, strokeRect, insetCut);
        } else {
            float[] strokeRadii = new float[8];
            fillRadii(strokeRadii, strokeRect, bottomCornersOnly);
            strokePath.addRoundRect(strokeRect, strokeRadii, Path.Direction.CW);
        }
    }

    private static void addChamferPath(Path path, RectF r, float cutPx) {
        float maxCut = Math.min(r.width(), r.height()) / 2f;
        float cut = Math.min(Math.max(0f, cutPx), maxCut);
        if (cut <= 0f) {
            path.addRect(r, Path.Direction.CW);
            return;
        }
        path.moveTo(r.left + cut, r.top);
        path.lineTo(r.right - cut, r.top);
        path.lineTo(r.right, r.top + cut);
        path.lineTo(r.right, r.bottom - cut);
        path.lineTo(r.right - cut, r.bottom);
        path.lineTo(r.left + cut, r.bottom);
        path.lineTo(r.left, r.bottom - cut);
        path.lineTo(r.left, r.top + cut);
        path.close();
    }

    private void fillRadii(float[] out, RectF r, boolean bottomOnly) {
        float limit = Math.min(r.width(), r.height()) / 2f;
        float value = Math.min(radiusPx, Math.max(0f, limit));
        if (bottomOnly) {
            out[0] = 0f;
            out[1] = 0f;
            out[2] = 0f;
            out[3] = 0f;
            out[4] = value;
            out[5] = value;
            out[6] = value;
            out[7] = value;
        } else {
            for (int i = 0; i < out.length; i++) {
                out[i] = value;
            }
        }
    }

    @Override
    protected boolean onStateChange(int[] state) {
        return false;
    }

    @Override
    public void setAlpha(int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        if (this.alpha == clamped) {
            return;
        }
        this.alpha = clamped;
        shadersReady = false;
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        tintPaint.setColorFilter(colorFilter);
        sheenPaint.setColorFilter(colorFilter);
        borderPaint.setColorFilter(colorFilter);
        leftEdgePaint.setColorFilter(colorFilter);
        bottomEdgePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void getOutline(Outline outline) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            outline.setEmpty();
            return;
        }
        if (oval) {
            outline.setOval(b);
            return;
        }
        if (cutCornerPx > 0f) {
            Path path = new Path();
            addChamferPath(path, new RectF(b), cutCornerPx);
            if (path.isConvex()) {
                outline.setConvexPath(path);
            } else {
                outline.setRect(b);
            }
            return;
        }
        if (radiusPx <= 0f) {
            outline.setRect(b);
            return;
        }
        if (!bottomCornersOnly) {
            outline.setRoundRect(b, Math.min(radiusPx,
                    Math.min(b.width(), b.height()) / 2f));
            return;
        }
        Path path = new Path();
        RectF r = new RectF(b);
        float[] cornerRadii = new float[8];
        fillRadii(cornerRadii, r, true);
        path.addRoundRect(r, cornerRadii, Path.Direction.CW);
        if (path.isConvex()) {
            outline.setConvexPath(path);
        } else {
            outline.setRect(b);
        }
    }

    static int withAlpha(int color, float alpha01) {
        float a = Math.max(0f, Math.min(1f, alpha01));
        return (color & 0x00FFFFFF) | (Math.round(a * 255f) << 24);
    }

    static int blend(int color1, int color2, float ratio) {
        float t = Math.max(0f, Math.min(1f, ratio));
        float inv = 1f - t;
        int a = Math.round(Color.alpha(color1) * inv + Color.alpha(color2) * t);
        int r = Math.round(Color.red(color1) * inv + Color.red(color2) * t);
        int g = Math.round(Color.green(color1) * inv + Color.green(color2) * t);
        int b = Math.round(Color.blue(color1) * inv + Color.blue(color2) * t);
        return Color.argb(a, r, g, b);
    }

    /** Scales the alpha channel of a color by a 0-100 percentage. */
    static int scaleAlpha(int color, int opacityPercent) {
        if (opacityPercent >= 100) {
            return color;
        }
        int alpha = (color >>> 24) & 0xFF;
        int scaled = Math.round(alpha * (Math.max(0, Math.min(100, opacityPercent)) / 100f));
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, scaled)) << 24);
    }
}
