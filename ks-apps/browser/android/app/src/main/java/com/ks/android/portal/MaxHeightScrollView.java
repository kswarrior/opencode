package com.ks.android.portal;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.widget.ScrollView;

/**
 * ScrollView capped to a maximum height so expanded tab groups get their own
 * bounded vertical scroll area inside the tab list.
 */
public class MaxHeightScrollView extends ScrollView {
    public interface OnScrollListener {
        void onScrollChanged(int scrollY);
    }

    private int maxHeight;
    private OnScrollListener scrollListener;

    public MaxHeightScrollView(Context context) {
        super(context);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setMaxHeight(int maxHeight) {
        if (this.maxHeight == maxHeight) {
            return;
        }
        this.maxHeight = maxHeight;
        requestLayout();
    }

    public void setOnScrollListener(OnScrollListener listener) {
        scrollListener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (maxHeight > 0) {
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(
                    maxHeight, MeasureSpec.AT_MOST);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && (canScrollVertically(1) || canScrollVertically(-1))) {
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(true);
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onScrollChanged(int left, int top, int oldLeft, int oldTop) {
        super.onScrollChanged(left, top, oldLeft, oldTop);
        if (scrollListener != null && top != oldTop) {
            scrollListener.onScrollChanged(top);
        }
    }
}
