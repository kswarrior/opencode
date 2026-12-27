package com.ks.android.portal;

import android.app.Activity;
import android.app.Dialog;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class GroupEditDialog {
    interface Listener {
        void onSave(String name, String icon, int color);
    }

    private static final int ICON_COLUMNS = 4;
    private static final int COLOR_COLUMNS = 6;
    private static final String CUSTOM_TILE = "__custom_svg__";

    private GroupEditDialog() {
    }

    static void show(final Activity activity, int titleRes, int positiveRes,
                     String initialName, String initialIcon, int initialColor,
                     final Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_group_edit);
        dialog.setCanceledOnTouchOutside(true);

        TextView title = dialog.findViewById(R.id.groupEditTitle);
        final EditText nameView = dialog.findViewById(R.id.groupEditName);
        final LinearLayout iconContainer = dialog.findViewById(R.id.groupEditIcons);
        final LinearLayout colorContainer = dialog.findViewById(R.id.groupEditColors);
        final EdgeBorderImageView customIconPreview =
                dialog.findViewById(R.id.groupEditCustomIconPreview);
        final EditText customSvgView = dialog.findViewById(R.id.groupEditCustomSvg);
        final View customColorPreview =
                dialog.findViewById(R.id.groupEditCustomColorPreview);
        final EditText customColorView = dialog.findViewById(R.id.groupEditCustomColor);
        final Button customColorApply =
                dialog.findViewById(R.id.groupEditCustomColorApply);
        final ScrollView scroll = dialog.findViewById(R.id.groupEditScroll);
        final OctagonIconView cancel = dialog.findViewById(R.id.groupEditCancel);
        final OctagonIconView save = dialog.findViewById(R.id.groupEditSave);

        float density = activity.getResources().getDisplayMetrics().density;
        int inputLineColor = activity.getResources().getColor(R.color.ks_red);
        nameView.setBackground(new InputUnderlineDrawable(inputLineColor, 2f * density));
        customSvgView.setBackground(new InputUnderlineDrawable(inputLineColor, 2f * density));
        customColorView.setBackground(new InputUnderlineDrawable(inputLineColor, 2f * density));

        title.setText(titleRes);
        String cancelLabel = activity.getString(R.string.tabs_cancel);
        String positiveLabel = activity.getString(positiveRes);
        cancel.setLongHorizontalSides(true);
        cancel.setFillWidth(true);
        cancel.setLabel(cancelLabel);
        cancel.setImageResource(R.drawable.ic_close);
        cancel.setContentDescription(cancelLabel);
        save.setLongHorizontalSides(true);
        save.setFillWidth(true);
        save.setLabel(positiveLabel);
        save.setImageResource(positiveRes == R.string.tabs_create
                ? R.drawable.ic_add : R.drawable.ic_check_dark);
        save.setContentDescription(positiveLabel);
        nameView.setText(initialName == null ? "" : initialName);
        nameView.setSelection(nameView.getText().length());

        final String normalizedIcon = GroupStyle.normalizeIcon(initialIcon);
        final boolean startsCustom = GroupStyle.isCustomIcon(normalizedIcon);
        final String[] selectedIcon = {
                startsCustom ? CUSTOM_TILE : normalizedIcon
        };
        final int[] selectedColor = {GroupStyle.normalizeColor(initialColor)};
        if (startsCustom) {
            customSvgView.setText(GroupStyle.svgCode(normalizedIcon));
        }
        if (GroupStyle.isCustomColor(selectedColor[0])) {
            customColorView.setText(GroupStyle.colorHex(selectedColor[0]));
        }

        final List<ImageView> iconViews = new ArrayList<ImageView>();
        final List<View> colorViews = new ArrayList<View>();

        buildIcons(activity, iconContainer, selectedIcon, selectedColor, iconViews,
                customSvgView, customIconPreview);
        buildColors(activity, colorContainer, selectedColor, iconViews,
                colorViews, customSvgView, customIconPreview, customColorPreview,
                customColorView);
        refreshIcons(activity, iconViews, selectedIcon[0], selectedColor[0],
                customSvgView, customIconPreview);
        refreshColors(activity, colorViews, customColorPreview, selectedColor[0]);

        customSvgView.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                String code = editable == null ? "" : editable.toString();
                if (!TextUtils.isEmpty(code.trim())) {
                    customSvgView.setError(null);
                    if (!CUSTOM_TILE.equals(selectedIcon[0])) {
                        selectedIcon[0] = CUSTOM_TILE;
                        refreshIcons(activity, iconViews, selectedIcon[0],
                                selectedColor[0], customSvgView, customIconPreview);
                        return;
                    }
                }
                refreshCustomSvgPreview(activity, customIconPreview, code, selectedColor[0]);
            }
        });

        customColorView.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                String raw = editable == null ? "" : editable.toString().trim();
                if (TextUtils.isEmpty(raw)) {
                    customColorView.setError(null);
                    return;
                }
                Integer parsed = GroupStyle.parseCustomColor(raw);
                if (parsed == null) {
                    return;
                }
                customColorView.setError(null);
                int color = parsed.intValue();
                if (selectedColor[0] != color) {
                    selectedColor[0] = color;
                    refreshColors(activity, colorViews, customColorPreview, color);
                    refreshIcons(activity, iconViews, selectedIcon[0], color,
                            customSvgView, customIconPreview);
                }
            }
        });

        final Runnable applyCustomColor = new Runnable() {
            @Override
            public void run() {
                String raw = customColorView.getText().toString().trim();
                Integer parsed = GroupStyle.parseCustomColor(raw);
                if (parsed == null) {
                    customColorView.setError(activity.getString(
                            R.string.tabs_group_color_invalid));
                    customColorView.requestFocus();
                    return;
                }
                customColorView.setError(null);
                selectedColor[0] = parsed.intValue();
                refreshColors(activity, colorViews, customColorPreview, selectedColor[0]);
                refreshIcons(activity, iconViews, selectedIcon[0], selectedColor[0],
                        customSvgView, customIconPreview);
            }
        };
        customColorApply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                applyCustomColor.run();
            }
        });
        customColorView.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    applyCustomColor.run();
                    return true;
                }
                return false;
            }
        });

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dialog.dismiss();
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submit(activity, dialog, nameView, selectedIcon, selectedColor,
                        customSvgView, customColorView, listener);
            }
        });
        nameView.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    submit(activity, dialog, nameView, selectedIcon, selectedColor,
                            customSvgView, customColorView, listener);
                    return true;
                }
                return false;
            }
        });

        dialog.show();
        DialogStyle.apply(activity, dialog);
        final int maxHeight = Math.max(dp(activity, 220),
                Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.55f));
        scroll.post(new Runnable() {
            @Override
            public void run() {
                if (scroll.getHeight() > maxHeight) {
                    ViewGroup.LayoutParams params = scroll.getLayoutParams();
                    params.height = maxHeight;
                    scroll.setLayoutParams(params);
                }
            }
        });
    }

    private static void buildIcons(final Activity activity, LinearLayout container,
                                   final String[] selectedIcon, final int[] selectedColor,
                                   final List<ImageView> iconViews,
                                   final EditText customSvgView,
                                   final ImageView customIconPreview) {
        int total = GroupStyle.ICON_KEYS.length + 1;
        for (int i = 0; i < total; i += ICON_COLUMNS) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            container.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            for (int j = i; j < i + ICON_COLUMNS; j++) {
                if (j < total) {
                    final boolean custom = j == GroupStyle.ICON_KEYS.length;
                    final String key = custom ? CUSTOM_TILE : GroupStyle.ICON_KEYS[j];
                    EdgeBorderImageView icon = new EdgeBorderImageView(activity);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                            0, dp(activity, 44), 1f);
                    int gap = dp(activity, 3);
                    params.setMargins(gap, gap, gap, gap);
                    icon.setLayoutParams(params);
                    InnerPageStyler.setBackgroundResource(activity, icon,
                            R.drawable.bg_choice_chip);
                    icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    int padding = dp(activity, 10);
                    icon.setPadding(padding, padding, padding, padding);
                    icon.setTag(key);
                    if (custom) {
                        icon.setContentDescription(activity.getString(
                                R.string.tabs_group_custom_icon_label));
                    } else {
                        icon.setContentDescription(key);
                    }
                    icon.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View view) {
                            selectedIcon[0] = key;
                            refreshIcons(activity, iconViews, key, selectedColor[0],
                                    customSvgView, customIconPreview);
                            if (custom) {
                                customSvgView.requestFocus();
                            }
                        }
                    });
                    iconViews.add(icon);
                    row.addView(icon);
                } else {
                    View spacer = new View(activity);
                    row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                }
            }
        }
    }

    private static void buildColors(final Activity activity, LinearLayout container,
                                    final int[] selectedColor,
                                    final List<ImageView> iconViews,
                                    final List<View> colorViews,
                                    final EditText customSvgView,
                                    final ImageView customIconPreview,
                                    final View customColorPreview,
                                    final EditText customColorView) {
        for (int i = 0; i < GroupStyle.COLORS.length; i += COLOR_COLUMNS) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            container.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            for (int j = i; j < i + COLOR_COLUMNS; j++) {
                if (j < GroupStyle.COLORS.length) {
                    final int color = GroupStyle.COLORS[j];
                    View swatch = new View(activity);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                            0, dp(activity, 36), 1f);
                    int gap = dp(activity, 3);
                    params.setMargins(gap, gap, gap, gap);
                    swatch.setLayoutParams(params);
                    swatch.setTag(Integer.valueOf(color));
                    swatch.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View view) {
                            selectedColor[0] = color;
                            customColorView.setError(null);
                            if (!TextUtils.isEmpty(customColorView.getText().toString())) {
                                customColorView.setText("");
                            }
                            refreshColors(activity, colorViews, customColorPreview, color);
                            refreshIcons(activity, iconViews, selectedIconKey(iconViews,
                                    customSvgView), color, customSvgView, customIconPreview);
                        }
                    });
                    colorViews.add(swatch);
                    row.addView(swatch);
                } else {
                    View spacer = new View(activity);
                    row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                }
            }
        }
    }

    private static String selectedIconKey(List<ImageView> iconViews, EditText customSvgView) {
        for (int i = 0; i < iconViews.size(); i++) {
            if (iconViews.get(i).isSelected()) {
                return String.valueOf(iconViews.get(i).getTag());
            }
        }
        return TextUtils.isEmpty(customSvgView.getText().toString().trim())
                ? GroupStyle.DEFAULT_ICON : CUSTOM_TILE;
    }

    private static void refreshIcons(Activity activity, List<ImageView> iconViews,
                                     String selectedIcon, int color,
                                     EditText customSvgView,
                                     ImageView customIconPreview) {
        String svgCode = customSvgView.getText().toString();
        int selectedTint = 0xFF08090B;
        for (int i = 0; i < iconViews.size(); i++) {
            ImageView icon = iconViews.get(i);
            String key = String.valueOf(icon.getTag());
            boolean selected = selectedIcon.equals(key);
            icon.setSelected(selected);
            int tint = selected ? selectedTint : color;
            if (CUSTOM_TILE.equals(key)) {
                SvgIconDrawable custom = SvgIconDrawable.create(svgCode, tint);
                if (custom != null) {
                    icon.setColorFilter(null);
                    icon.setImageDrawable(custom);
                } else {
                    icon.setImageResource(R.drawable.ic_page_style);
                    icon.setColorFilter(tint);
                }
            } else {
                icon.setImageResource(GroupStyle.iconRes(key));
                icon.setColorFilter(tint);
            }
        }
        if (customIconPreview instanceof EdgeBorderImageView) {
            ((EdgeBorderImageView) customIconPreview)
                    .setEdgeHighlighted(CUSTOM_TILE.equals(selectedIcon));
        }
        refreshCustomSvgPreview(activity, customIconPreview, svgCode, color);
    }

    private static void refreshCustomSvgPreview(Activity activity,
                                                ImageView preview, String svgCode,
                                                int color) {
        if (preview == null) {
            return;
        }
        SvgIconDrawable custom = SvgIconDrawable.create(svgCode, color);
        if (custom != null) {
            preview.setColorFilter(null);
            preview.setImageDrawable(custom);
        } else {
            preview.setImageResource(R.drawable.ic_page_style);
            preview.setColorFilter(0xFF71717A);
        }
    }

    private static void refreshColors(Activity activity, List<View> colorViews,
                                      View customColorPreview, int selectedColor) {
        boolean customSelected = GroupStyle.isCustomColor(selectedColor);
        for (int i = 0; i < colorViews.size(); i++) {
            View view = colorViews.get(i);
            int color = ((Integer) view.getTag()).intValue();
            view.setBackground(new OctagonSwatchDrawable(activity, color,
                    color == selectedColor));
        }
        if (customColorPreview != null) {
            customColorPreview.setBackground(new OctagonSwatchDrawable(activity,
                    selectedColor, customSelected));
        }
    }

    private static void submit(Activity activity, Dialog dialog, EditText nameView,
                               String[] selectedIcon, int[] selectedColor,
                               EditText customSvgView, EditText customColorView,
                               Listener listener) {
        String name = nameView.getText().toString().trim();
        if (TextUtils.isEmpty(name)) {
            nameView.setError(activity.getString(R.string.tabs_group_name_empty));
            nameView.requestFocus();
            return;
        }
        String svgCode = customSvgView.getText().toString().trim();
        String icon;
        if (CUSTOM_TILE.equals(selectedIcon[0])) {
            if (TextUtils.isEmpty(svgCode)
                    || SvgIconDrawable.create(svgCode, selectedColor[0]) == null) {
                customSvgView.setError(activity.getString(R.string.tabs_group_svg_invalid));
                customSvgView.requestFocus();
                return;
            }
            icon = GroupStyle.customIcon(svgCode);
        } else {
            icon = selectedIcon[0];
        }
        String colorRaw = customColorView.getText().toString().trim();
        if (!TextUtils.isEmpty(colorRaw) && GroupStyle.parseCustomColor(colorRaw) == null) {
            customColorView.setError(activity.getString(R.string.tabs_group_color_invalid));
            customColorView.requestFocus();
            return;
        }
        if (listener != null) {
            listener.onSave(name, icon, selectedColor[0]);
        }
        dialog.dismiss();
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
