package com.ks.android.mcpe.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

public final class ContentListUiHelper {

    private ContentListUiHelper() {
    }

    public static void apply(Activity activity) {
        try {
            wireSearchToggle(activity);
        } catch (Throwable ignored) {
        }
    }

    private static int id(Activity activity, String name) {
        return activity.getResources().getIdentifier(name, "id", activity.getPackageName());
    }

    private static void wireSearchToggle(Activity activity) {
        int toggleId = id(activity, "search_toggle");
        int inputId = id(activity, "search_edit_text");
        if (toggleId == 0 || inputId == 0) {
            return;
        }
        View toggle = activity.findViewById(toggleId);
        View found = activity.findViewById(inputId);
        if (toggle == null || !(found instanceof EditText)) {
            return;
        }
        EditText input = (EditText) found;
        boolean[] expanded = {false};
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                    && event.getAction() == android.view.KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || enter) {
                InputMethodManager imm =
                        (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
                }
                return true;
            }
            return false;
        });
        toggle.setOnClickListener(v -> {
            if (!expanded[0]) {
                expanded[0] = true;
                input.setVisibility(View.VISIBLE);
                animateWidth(input, 0, searchTargetWidth(activity, input), 250, null);
                input.requestFocus();
                InputMethodManager imm =
                        (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                }
            } else if (input.getText().toString().trim().isEmpty()) {
                expanded[0] = false;
                InputMethodManager imm =
                        (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                }
                animateWidth(input, input.getWidth(), 0, 250, () -> {
                    input.clearFocus();
                    input.setVisibility(View.GONE);
                });
            }
        });
    }

    private static int searchTargetWidth(Activity activity, View input) {
        View parent = (View) input.getParent();
        int width = parent != null ? parent.getWidth() : 0;
        if (width <= 0) {
            width = activity.getResources().getDisplayMetrics().widthPixels;
        }
        return width / 4;
    }

    private static void animateWidth(View view, int from, int to, long duration, Runnable endAction) {
        ValueAnimator animator = ValueAnimator.ofInt(from, to);
        animator.setDuration(duration);
        animator.addUpdateListener(a -> {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            lp.width = (Integer) a.getAnimatedValue();
            view.setLayoutParams(lp);
        });
        if (endAction != null) {
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    endAction.run();
                }
            });
        }
        animator.start();
    }
}
