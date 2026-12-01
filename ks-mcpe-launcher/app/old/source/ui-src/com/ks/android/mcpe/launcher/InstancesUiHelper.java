package com.ks.android.mcpe.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class InstancesUiHelper {

    private static final String TAG = "KsInstancesUi";

    private InstancesUiHelper() {
    }

    public static void apply(Activity activity) {
        wire(activity, "back", InstancesUiHelper::wireBack);
        wire(activity, "filter", InstancesUiHelper::wireFilterDropdown);
        wire(activity, "search", InstancesUiHelper::wireSearchToggle);
        Log.d(TAG, "applied ids back=0x" + Integer.toHexString(id(activity, "instances_back"))
                + " dropdown=0x" + Integer.toHexString(id(activity, "filter_dropdown"))
                + " toggle=0x" + Integer.toHexString(id(activity, "search_toggle")));
    }

    private static void wire(Activity activity, String name, WireAction action) {
        try {
            action.wire(activity);
        } catch (Throwable t) {
            Log.w(TAG, "wire " + name + " failed", t);
        }
    }

    private interface WireAction {
        void wire(Activity activity);
    }

    private static int id(Activity activity, String name) {
        return activity.getResources().getIdentifier(name, "id", activity.getPackageName());
    }

    private static String str(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "string", activity.getPackageName());
        return id == 0 ? name : activity.getString(id);
    }

    private static void wireBack(Activity activity) {
        int id = id(activity, "instances_back");
        if (id == 0) {
            return;
        }
        View back = activity.findViewById(id);
        if (back != null) {
            back.setOnClickListener(v -> activity.finish());
        }
    }

    private static void wireFilterDropdown(Activity activity) {
        int id = id(activity, "filter_dropdown");
        if (id == 0) {
            return;
        }
        View found = activity.findViewById(id);
        if (!(found instanceof TextView)) {
            return;
        }
        TextView dropdown = (TextView) found;
        String[] items = {str(activity, "filter_all"), str(activity, "filter_custom")};
        int current = currentFilter(activity);
        if (current < 0 || current >= items.length) {
            current = 0;
        }
        dropdown.setText(items[current]);
        dropdown.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(activity, v);
            for (int i = 0; i < items.length; i++) {
                menu.getMenu().add(0, i, i, items[i]);
            }
            menu.setOnMenuItemClickListener(item -> {
                int which = item.getItemId();
                if (which < 0 || which >= items.length) {
                    return false;
                }
                dropdown.setText(items[which]);
                setCurrentFilter(activity, which);
                invokeApplyFilters(activity);
                return true;
            });
            menu.show();
        });
    }

    private static int currentFilter(Activity activity) {
        try {
            Field field = activity.getClass().getDeclaredField("currentFilter");
            field.setAccessible(true);
            return field.getInt(activity);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void setCurrentFilter(Activity activity, int value) {
        try {
            Field field = activity.getClass().getDeclaredField("currentFilter");
            field.setAccessible(true);
            field.setInt(activity, value);
        } catch (Throwable ignored) {
        }
    }

    private static void invokeApplyFilters(Activity activity) {
        try {
            Method method = activity.getClass().getDeclaredMethod("applyFilters");
            method.setAccessible(true);
            method.invoke(activity);
        } catch (Throwable ignored) {
        }
    }

    private static void wireSearchToggle(Activity activity) {
        int toggleId = id(activity, "search_toggle");
        int inputId = id(activity, "search_input");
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
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    || enter) {
                invokeApplyFilters(activity);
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
