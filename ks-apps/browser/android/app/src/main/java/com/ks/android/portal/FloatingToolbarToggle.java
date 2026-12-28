package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.Collections;

public class FloatingToolbarToggle extends View {
    public static final int EDGE_NONE = 0;
    public static final int EDGE_LEFT = 1;
    public static final int EDGE_TOP = 2;
    public static final int EDGE_RIGHT = 3;
    public static final int EDGE_BOTTOM = 4;

    public interface Listener {
        void onToggle();

        void onPositionChanged();
    }

    private static final int SHAPE_SIDES = 8;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final Path clipPath = new Path();
    private final Path borderPath = new Path();
    private final Path innerPath = new Path();
    private final RectF visualRect = new RectF();
    private final RectF borderRect = new RectF();
    private final RectF innerRect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable holdRunnable = new Runnable() {
        @Override
        public void run() {
            beginDrag();
        }
    };

    private final float density;
    private final float snapDistance;
    private final int touchSlop;
    private final int textColor;

    private Listener listener;
    private boolean collapsed;
    private boolean dragging;
    private boolean pressed;
    private boolean moved;
    private boolean restored;
    private boolean moveable = true;
    private int dockEdge = EDGE_RIGHT;
    private int accentColor;
    private float viewWidth;
    private float viewHeight;
    private float downRawX;
    private float downRawY;
    private float lastRawX;
    private float lastRawY;

    public FloatingToolbarToggle(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        viewWidth = 56f * density;
        viewHeight = 56f * density;
        snapDistance = 44f * density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        accentColor = getResources().getColor(R.color.ks_red);
        textColor = getResources().getColor(R.color.ks_text);

        fillPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeJoin(Paint.Join.MITER);
        innerStrokePaint.setStyle(Paint.Style.STROKE);
        innerStrokePaint.setStrokeJoin(Paint.Join.MITER);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeWidth(4f * density);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        setClickable(true);
        setFocusable(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setCollapsed(boolean collapsed) {
        if (this.collapsed == collapsed) {
            return;
        }
        this.collapsed = collapsed;
        invalidate();
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    public void setToggleSize(int widthDp, int heightDp) {
        float newWidth = Math.max(1, widthDp) * density;
        float newHeight = Math.max(1, heightDp) * density;
        if (Math.abs(newWidth - viewWidth) < 0.5f
                && Math.abs(newHeight - viewHeight) < 0.5f) {
            return;
        }
        viewWidth = newWidth;
        viewHeight = newHeight;
        requestLayout();
    }

    public void setAccentColor(int color) {
        if (color == 0 || color == accentColor) {
            return;
        }
        accentColor = color;
        invalidate();
    }

    public void setMoveable(boolean moveable) {
        if (this.moveable == moveable) {
            return;
        }
        this.moveable = moveable;
        if (!moveable) {
            cancelHold();
            if (dragging) {
                dragging = false;
                animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                invalidate();
            }
        }
    }

    public boolean isMoveable() {
        return moveable;
    }

    public void restorePosition(int edge, float centerX, float centerY) {
        if (edge < EDGE_NONE || edge > EDGE_BOTTOM) {
            edge = EDGE_RIGHT;
        }
        applyRestore(edge, centerX, centerY);
    }

    public int getDockEdge() {
        return dockEdge;
    }

    public float getCenterX() {
        return getX() + toggleWidth() / 2f;
    }

    public float getCenterY() {
        return getY() + toggleHeight() / 2f;
    }

    public void reclamp() {
        if (!restored || dragging) {
            return;
        }
        View parent = getParentView();
        if (parent == null || contentWidth(parent) <= 0 || contentHeight(parent) <= 0) {
            return;
        }
        dockAt(dockEdge, getCenterX(), getCenterY());
    }

    private void applyRestore(final int edge, final float centerX, final float centerY) {
        final View parent = getParentView();
        if (parent == null || parent.getWidth() <= 0 || parent.getHeight() <= 0) {
            post(new Runnable() {
                @Override
                public void run() {
                    applyRestore(edge, centerX, centerY);
                }
            });
            return;
        }
        restored = true;
        float areaLeft = parent.getPaddingLeft();
        float areaTop = parent.getPaddingTop();
        float areaRight = parent.getWidth() - parent.getPaddingRight();
        float areaBottom = parent.getHeight() - parent.getPaddingBottom();
        float cx = centerX < 0f ? (areaLeft + areaRight) / 2f : centerX;
        float cy = centerY < 0f ? (areaTop + areaBottom) / 2f : centerY;
        dockAt(edge, cx, cy);
    }

    private void beginDrag() {
        if (dragging || !moveable) {
            return;
        }
        cancelHold();
        dragging = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start();
        invalidate();
    }

    private void endDrag() {
        dragging = false;
        animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        settle();
        invalidate();
    }

    private void settle() {
        View parent = getParentView();
        if (parent == null) {
            return;
        }
        float areaLeft = parent.getPaddingLeft();
        float areaTop = parent.getPaddingTop();
        float areaRight = parent.getWidth() - parent.getPaddingRight();
        float areaBottom = parent.getHeight() - parent.getPaddingBottom();
        float width = toggleWidth();
        float height = toggleHeight();
        float x = getX();
        float y = getY();
        float left = x - areaLeft;
        float right = areaRight - width - x;
        float top = y - areaTop;
        float bottom = areaBottom - height - y;
        float nearest = Math.min(Math.min(left, right), Math.min(top, bottom));
        if (nearest <= snapDistance) {
            int edge;
            if (nearest == left) {
                edge = EDGE_LEFT;
            } else if (nearest == right) {
                edge = EDGE_RIGHT;
            } else if (nearest == top) {
                edge = EDGE_TOP;
            } else {
                edge = EDGE_BOTTOM;
            }
            dockAt(edge, getCenterX(), getCenterY());
        } else {
            dockAt(EDGE_NONE, getCenterX(), getCenterY());
        }
        if (listener != null) {
            listener.onPositionChanged();
        }
    }

    private void dockAt(int edge, float centerX, float centerY) {
        View parent = getParentView();
        if (parent == null) {
            return;
        }
        float width = toggleWidth();
        float height = toggleHeight();
        float areaLeft = parent.getPaddingLeft();
        float areaTop = parent.getPaddingTop();
        float areaRight = parent.getWidth() - parent.getPaddingRight();
        float areaBottom = parent.getHeight() - parent.getPaddingBottom();
        float maxX = Math.max(areaLeft, areaRight - width);
        float maxY = Math.max(areaTop, areaBottom - height);

        dockEdge = edge;
        if (edge == EDGE_LEFT) {
            setX(areaLeft);
            setY(clamp(centerY - height / 2f, areaTop, maxY));
        } else if (edge == EDGE_RIGHT) {
            setX(maxX);
            setY(clamp(centerY - height / 2f, areaTop, maxY));
        } else if (edge == EDGE_TOP) {
            setX(clamp(centerX - width / 2f, areaLeft, maxX));
            setY(areaTop);
        } else if (edge == EDGE_BOTTOM) {
            setX(clamp(centerX - width / 2f, areaLeft, maxX));
            setY(maxY);
        } else {
            dockEdge = EDGE_NONE;
            setX(clamp(centerX - width / 2f, areaLeft, maxX));
            setY(clamp(centerY - height / 2f, areaTop, maxY));
        }
        invalidate();
        updateGestureExclusion();
    }

    private void updateGestureExclusion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && getWidth() > 0 && getHeight() > 0) {
            setSystemGestureExclusionRects(Collections.singletonList(
                    new Rect(0, 0, getWidth(), getHeight())));
        }
    }

    private void moveBy(float dx, float dy) {
        View parent = getParentView();
        if (parent == null) {
            return;
        }
        float areaLeft = parent.getPaddingLeft();
        float areaTop = parent.getPaddingTop();
        float areaRight = parent.getWidth() - parent.getPaddingRight();
        float areaBottom = parent.getHeight() - parent.getPaddingBottom();
        setX(clamp(getX() + dx, areaLeft,
                Math.max(areaLeft, areaRight - toggleWidth())));
        setY(clamp(getY() + dy, areaTop,
                Math.max(areaTop, areaBottom - toggleHeight())));
    }

    private float toggleWidth() {
        return getWidth() > 0 ? getWidth() : viewWidth;
    }

    private float toggleHeight() {
        return getHeight() > 0 ? getHeight() : viewHeight;
    }

    private View getParentView() {
        return getParent() instanceof View ? (View) getParent() : null;
    }

    private static int contentWidth(View parent) {
        return parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
    }

    private static int contentHeight(View parent) {
        return parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
    }

    private static float clamp(float value, float min, float max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                resolveSize(Math.round(viewWidth), widthMeasureSpec),
                resolveSize(Math.round(viewHeight), heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (restored && !dragging) {
            dockAt(dockEdge, getCenterX(), getCenterY());
        }
        updateGestureExclusion();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        computeVisualRect();
        if (visualRect.width() <= 0f || visualRect.height() <= 0f) {
            return;
        }

        buildOctagon(clipPath, visualRect);
        float borderWidth = 1.75f * density;
        float borderInset = borderWidth / 2f + 0.5f * density;
        borderRect.set(visualRect);
        borderRect.inset(borderInset, borderInset);
        if (borderRect.width() > 1f && borderRect.height() > 1f) {
            buildOctagon(borderPath, borderRect);
        } else {
            borderPath.reset();
        }
        float rimInset = Math.min(borderInset + 2.4f * density,
                Math.min(visualRect.width(), visualRect.height()) * 0.22f);
        innerRect.set(visualRect);
        innerRect.inset(rimInset, rimInset);
        if (innerRect.width() > 1f && innerRect.height() > 1f) {
            buildOctagon(innerPath, innerRect);
        } else {
            innerPath.reset();
        }

        boolean active = dragging || pressed;
        int red = Color.red(accentColor);
        int green = Color.green(accentColor);
        int blue = Color.blue(accentColor);
        int fillRed = Math.min(255, 16 + red * 24 / 100);
        int fillGreen = Math.min(255, 18 + green * 24 / 100);
        int fillBlue = Math.min(255, 24 + blue * 24 / 100);
        // The floating toggle has its own faceted glass appearance,
        // independent from the app pages style customization.
        int baseColor = Color.rgb(fillRed, fillGreen, fillBlue);
        float fillAlpha = dragging ? 0.88f : (pressed ? 0.82f : 0.74f);
        int topFill = GlassDrawable.blend(baseColor, Color.WHITE,
                active ? 0.20f : 0.14f);
        int midFill = GlassDrawable.blend(baseColor, accentColor, 0.10f);
        int bottomFill = GlassDrawable.blend(baseColor, Color.BLACK,
                dragging ? 0.24f : 0.30f);
        fillPaint.setShader(new LinearGradient(
                visualRect.left, visualRect.top, visualRect.right, visualRect.bottom,
                new int[]{
                        GlassDrawable.withAlpha(topFill, fillAlpha),
                        GlassDrawable.withAlpha(midFill, fillAlpha),
                        GlassDrawable.withAlpha(bottomFill, fillAlpha)
                },
                new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawPath(clipPath, fillPaint);

        canvas.save();
        canvas.clipPath(clipPath);
        sheenPaint.setShader(new LinearGradient(
                0f, visualRect.top, 0f,
                visualRect.top + visualRect.height() * 0.62f,
                new int[]{
                        GlassDrawable.withAlpha(Color.WHITE, active ? 0.26f : 0.18f),
                        GlassDrawable.withAlpha(Color.WHITE, 0.05f),
                        GlassDrawable.withAlpha(Color.WHITE, 0f)
                },
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(visualRect, sheenPaint);
        canvas.restore();

        if (dragging) {
            glowPaint.setColor(GlassDrawable.withAlpha(accentColor, 0.55f));
            glowPaint.setStrokeWidth(4.5f * density);
            canvas.drawPath(borderPath.isEmpty() ? clipPath : borderPath, glowPaint);
        }

        if (!innerPath.isEmpty()) {
            innerStrokePaint.setStrokeWidth((active ? 1.15f : 1f) * density);
            innerStrokePaint.setShader(new LinearGradient(
                    visualRect.left, visualRect.top, visualRect.left, visualRect.bottom,
                    new int[]{
                            GlassDrawable.withAlpha(Color.WHITE, active ? 0.28f : 0.22f),
                            GlassDrawable.withAlpha(Color.WHITE, 0.04f)
                    },
                    null, Shader.TileMode.CLAMP));
            canvas.drawPath(innerPath, innerStrokePaint);
        }

        if (!borderPath.isEmpty()) {
            strokePaint.setStrokeWidth(borderWidth);
            if (accentColor == getResources().getColor(R.color.ks_red)) {
                strokePaint.setShader(new LinearGradient(
                        visualRect.left, visualRect.top, visualRect.left, visualRect.bottom,
                        new int[]{
                                GlassDrawable.withAlpha(0xFFFF1F1F, 0.98f),
                                GlassDrawable.withAlpha(0xFFB40000, active ? 0.94f : 0.86f),
                                GlassDrawable.withAlpha(0xFF3D0000, 0.76f)
                        },
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            } else {
                int topBorder = GlassDrawable.blend(accentColor, Color.WHITE,
                        active ? 0.62f : 0.46f);
                int midBorder = GlassDrawable.blend(accentColor, Color.WHITE, 0.10f);
                int bottomBorder = GlassDrawable.blend(accentColor, Color.BLACK,
                        dragging ? 0.10f : 0.24f);
                strokePaint.setShader(new LinearGradient(
                        visualRect.left, visualRect.top, visualRect.right, visualRect.bottom,
                        new int[]{
                                GlassDrawable.withAlpha(topBorder, 0.98f),
                                GlassDrawable.withAlpha(midBorder, active ? 0.94f : 0.86f),
                                GlassDrawable.withAlpha(bottomBorder, 0.76f)
                        },
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            }
            canvas.drawPath(borderPath, strokePaint);
        }

        iconPaint.setColor(dragging ? textColor : accentColor);
        iconPaint.setStrokeWidth((dockEdge == EDGE_NONE ? 2.4f : 1.8f) * density);
        drawChevron(canvas);
    }

    private static void buildOctagon(Path path, RectF rect) {
        float centerX = rect.centerX();
        float centerY = rect.centerY();
        float radiusX = rect.width() / 2f;
        float radiusY = rect.height() / 2f;
        float start = (float) (-Math.PI / 2.0 + Math.PI / SHAPE_SIDES);
        float step = (float) (Math.PI * 2.0 / SHAPE_SIDES);
        path.reset();
        for (int i = 0; i < SHAPE_SIDES; i++) {
            float angle = start + i * step;
            float x = centerX + (float) Math.cos(angle) * radiusX;
            float y = centerY + (float) Math.sin(angle) * radiusY;
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        path.close();
    }

    private void computeVisualRect() {
        float w = getWidth();
        float h = getHeight();
        float min = Math.min(w, h);
        float thickness = Math.max(10f * density, min * 0.28f);
        if (dockEdge == EDGE_LEFT) {
            float length = Math.min(h, Math.max(20f * density, h * 0.86f));
            visualRect.set(0f, (h - length) / 2f, thickness, (h + length) / 2f);
        } else if (dockEdge == EDGE_RIGHT) {
            float length = Math.min(h, Math.max(20f * density, h * 0.86f));
            visualRect.set(w - thickness, (h - length) / 2f, w, (h + length) / 2f);
        } else if (dockEdge == EDGE_TOP) {
            float length = Math.min(w, Math.max(20f * density, w * 0.86f));
            visualRect.set((w - length) / 2f, 0f, (w + length) / 2f, thickness);
        } else if (dockEdge == EDGE_BOTTOM) {
            float length = Math.min(w, Math.max(20f * density, w * 0.86f));
            visualRect.set((w - length) / 2f, h - thickness, (w + length) / 2f, h);
        } else {
            float inset = Math.max(4f * density, min * 0.07f);
            visualRect.set(inset, inset, w - inset, h - inset);
        }
    }

    private void drawChevron(Canvas canvas) {
        float min = Math.min(getWidth(), getHeight());
        float size = (dockEdge == EDGE_NONE ? 0.36f : 0.18f) * min;
        float cx = visualRect.centerX();
        float cy = visualRect.centerY();
        float halfWidth = size / 2f;
        float halfHeight = size / 4f;
        iconPath.reset();
        if (collapsed) {
            iconPath.moveTo(cx - halfWidth, cy - halfHeight);
            iconPath.lineTo(cx, cy + halfHeight);
            iconPath.lineTo(cx + halfWidth, cy - halfHeight);
        } else {
            iconPath.moveTo(cx - halfWidth, cy + halfHeight);
            iconPath.lineTo(cx, cy - halfHeight);
            iconPath.lineTo(cx + halfWidth, cy + halfHeight);
        }
        canvas.drawPath(iconPath, iconPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                lastRawX = downRawX;
                lastRawY = downRawY;
                moved = false;
                pressed = true;
                invalidate();
                if (moveable) {
                    ViewParent parent = getParent();
                    if (parent != null) {
                        parent.requestDisallowInterceptTouchEvent(true);
                    }
                    handler.postDelayed(holdRunnable,
                            ViewConfiguration.getLongPressTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                float rawX = event.getRawX();
                float rawY = event.getRawY();
                boolean beyondSlop = Math.abs(rawX - downRawX) > touchSlop
                        || Math.abs(rawY - downRawY) > touchSlop;
                if (beyondSlop) {
                    moved = true;
                }
                if (moveable) {
                    if (!dragging && beyondSlop) {
                        beginDrag();
                    }
                    if (dragging) {
                        moveBy(rawX - lastRawX, rawY - lastRawY);
                    }
                }
                lastRawX = rawX;
                lastRawY = rawY;
                return true;
            case MotionEvent.ACTION_UP:
                cancelHold();
                pressed = false;
                if (dragging) {
                    endDrag();
                } else if (!moved) {
                    performClick();
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelHold();
                pressed = false;
                if (dragging) {
                    endDrag();
                }
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        if (listener != null) {
            listener.onToggle();
        }
        return true;
    }

    private void cancelHold() {
        handler.removeCallbacks(holdRunnable);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelHold();
        pressed = false;
        super.onDetachedFromWindow();
    }
}
