package com.ks.android.portal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.widget.SeekBar;

/**
 * SeekBar with a dark red track outlined in red and an eight-sided thumb with
 * a red border.
 */
public class KsSeekBar extends SeekBar {
    private static final float TRACK_HEIGHT_DP = 8f;
    private static final float TRACK_STROKE_DP = 1.5f;
    private static final float THUMB_SIZE_DP = 24f;
    private static final float THUMB_STROKE_DP = 2f;
    private static final float MIN_HEIGHT_DP = 40f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trackClipPath = new Path();
    private final Path thumbPath = new Path();
    private final RectF trackRect = new RectF();
    private final RectF progressRect = new RectF();

    private final float density;
    private final float trackHeight;
    private final float trackStroke;
    private final float thumbSize;
    private final float thumbStroke;
    private final float minHeight;
    private final int trackColor;
    private final int progressColor;
    private final int borderColor;
    private final int thumbColor;
    private final int pressedThumbColor;
    private final int pressedBorderColor;

    public KsSeekBar(Context context) {
        this(context, null);
    }

    public KsSeekBar(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.seekBarStyle);
    }

    public KsSeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        density = context.getResources().getDisplayMetrics().density;
        trackHeight = TRACK_HEIGHT_DP * density;
        trackStroke = TRACK_STROKE_DP * density;
        thumbSize = THUMB_SIZE_DP * density;
        thumbStroke = THUMB_STROKE_DP * density;
        minHeight = MIN_HEIGHT_DP * density;

        trackColor = context.getResources().getColor(R.color.ks_red_dark);
        progressColor = context.getResources().getColor(R.color.ks_red_mid);
        borderColor = context.getResources().getColor(R.color.ks_red);
        thumbColor = context.getResources().getColor(R.color.ks_red_dark);
        pressedThumbColor = context.getResources().getColor(R.color.ks_red_pressed);
        pressedBorderColor = context.getResources().getColor(R.color.ks_red_soft);

        trackPaint.setStyle(Paint.Style.FILL);
        progressPaint.setStyle(Paint.Style.FILL);
        trackBorderPaint.setStyle(Paint.Style.STROKE);
        trackBorderPaint.setStrokeWidth(trackStroke);
        thumbFillPaint.setStyle(Paint.Style.FILL);
        thumbBorderPaint.setStyle(Paint.Style.STROKE);
        thumbBorderPaint.setStrokeWidth(thumbStroke);
        thumbBorderPaint.setStrokeJoin(Paint.Join.MITER);

        int sidePadding = Math.round(thumbSize / 2f + density);
        setPadding(sidePadding, getPaddingTop(), sidePadding, getPaddingBottom());
        setMinimumHeight(Math.round(minHeight));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredWidth = getSuggestedMinimumWidth() + getPaddingLeft() + getPaddingRight();
        int desiredHeight = Math.round(minHeight) + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        if (right <= left) {
            return;
        }
        float centerY = getPaddingTop()
                + (getHeight() - getPaddingTop() - getPaddingBottom()) / 2f;

        float halfTrack = trackHeight / 2f;
        float trackInset = trackStroke / 2f;
        trackRect.set(left, centerY - halfTrack + trackInset,
                right, centerY + halfTrack - trackInset);
        float trackRadius = trackRect.height() / 2f;
        trackClipPath.reset();
        trackClipPath.addRoundRect(trackRect, trackRadius, trackRadius,
                Path.Direction.CW);

        int max = getMax();
        float fraction = max > 0
                ? Math.max(0f, Math.min(1f, getProgress() / (float) max)) : 0f;
        boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        float thumbX = rtl
                ? right - (right - left) * fraction
                : left + (right - left) * fraction;

        int alpha = isEnabled() ? 255 : 96;
        trackPaint.setColor(trackColor);
        trackPaint.setAlpha(alpha);
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint);

        float progressLeft = rtl ? thumbX : left;
        float progressRight = rtl ? right : thumbX;
        if (progressRight > progressLeft) {
            progressPaint.setColor(progressColor);
            progressPaint.setAlpha(alpha);
            int saveCount = canvas.save();
            canvas.clipPath(trackClipPath);
            progressRect.set(progressLeft, trackRect.top,
                    progressRight, trackRect.bottom);
            canvas.drawRect(progressRect, progressPaint);
            canvas.restoreToCount(saveCount);
        }

        trackBorderPaint.setColor(borderColor);
        trackBorderPaint.setAlpha(alpha);
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackBorderPaint);

        boolean active = isPressed() || isFocused();
        thumbFillPaint.setColor(active ? pressedThumbColor : thumbColor);
        thumbFillPaint.setAlpha(alpha);
        thumbBorderPaint.setColor(active ? pressedBorderColor : borderColor);
        thumbBorderPaint.setAlpha(alpha);

        float halfThumb = thumbSize / 2f - thumbStroke / 2f;
        float thumbLeft = thumbX - halfThumb;
        float thumbRight = thumbX + halfThumb;
        float thumbTop = centerY - halfThumb;
        float thumbBottom = centerY + halfThumb;
        float thumbSide = halfThumb * 2f;
        float cut = thumbSide * (1f - 1f / (float) Math.sqrt(2.0));
        thumbPath.reset();
        thumbPath.moveTo(thumbLeft + cut, thumbTop);
        thumbPath.lineTo(thumbRight - cut, thumbTop);
        thumbPath.lineTo(thumbRight, thumbTop + cut);
        thumbPath.lineTo(thumbRight, thumbBottom - cut);
        thumbPath.lineTo(thumbRight - cut, thumbBottom);
        thumbPath.lineTo(thumbLeft + cut, thumbBottom);
        thumbPath.lineTo(thumbLeft, thumbBottom - cut);
        thumbPath.lineTo(thumbLeft, thumbTop + cut);
        thumbPath.close();
        canvas.drawPath(thumbPath, thumbFillPaint);
        canvas.drawPath(thumbPath, thumbBorderPaint);
    }
}
