package com.ks.android.portal;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class ToolbarActivity extends Activity {
    private static final int[] COLORS = {
            0xFFF5F5F5, 0xFFE4E4E7, 0xFFD4D4D8, 0xFFBFBFC7,
            0xFFA1A1AA, 0xFF8A8A93, 0xFF71717A, 0xFF5C5C66,
            0xFF52525B, 0xFF3F3F46, 0xFF292B30, 0xFF191B20
    };
    private static final int[] POSITION_EDGES = {
            FloatingToolbarToggle.EDGE_RIGHT,
            FloatingToolbarToggle.EDGE_LEFT,
            FloatingToolbarToggle.EDGE_TOP,
            FloatingToolbarToggle.EDGE_BOTTOM,
            FloatingToolbarToggle.EDGE_NONE
    };
    private static final int[] POSITION_LABELS = {
            R.string.toolbar_position_right,
            R.string.toolbar_position_left,
            R.string.toolbar_position_top,
            R.string.toolbar_position_bottom,
            R.string.toolbar_position_center
    };

    private FloatingToolbarToggle preview;
    private TextView widthValue;
    private TextView heightValue;
    private TextView modeSummary;
    private TextView previewHint;
    private SeekBar widthBar;
    private SeekBar heightBar;
    private View topPreview;
    private ImageView topPreviewLogo;
    private TextView topPreviewUrl;
    private TextView topPreviewTabs;
    private ImageView topPreviewMenu;
    private TextView topOpacityValue;
    private TextView topRadiusValue;
    private TextView topTintValue;
    private TextView topSheenValue;
    private TextView topButtonRadiusValue;
    private SeekBar topOpacityBar;
    private SeekBar topRadiusBar;
    private SeekBar topTintBar;
    private SeekBar topSheenBar;
    private SeekBar topButtonRadiusBar;
    private Switch topBordersSwitch;
    private Switch topBottomAccentSwitch;
    private Switch showSiteLogoSwitch;
    private Switch showTabsButtonSwitch;
    private Switch showMenuButtonSwitch;
    private boolean loadingTop;
    private final List<View> colorViews = new ArrayList<View>();
    private final List<TextView> modeChips = new ArrayList<TextView>();
    private final List<TextView> positionChips = new ArrayList<TextView>();
    private final List<TextView> addressChips = new ArrayList<TextView>();

    private int selectedColor;
    private String selectedMode;
    private int selectedEdge;
    private boolean addressBottom;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_toolbar);

        ImageButton back = findViewById(R.id.toolbarBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        preview = findViewById(R.id.toolbarPreview);
        widthValue = findViewById(R.id.toolbarWidthValue);
        heightValue = findViewById(R.id.toolbarHeightValue);
        modeSummary = findViewById(R.id.toolbarModeSummary);
        previewHint = findViewById(R.id.toolbarPreviewHint);
        widthBar = findViewById(R.id.toolbarWidth);
        heightBar = findViewById(R.id.toolbarHeight);

        preview.setMoveable(false);
        preview.setListener(new FloatingToolbarToggle.Listener() {
            @Override
            public void onToggle() {
                preview.setCollapsed(!preview.isCollapsed());
                preview.setContentDescription(getString(preview.isCollapsed()
                        ? R.string.expand_toolbar : R.string.collapse_toolbar));
            }

            @Override
            public void onPositionChanged() {
                selectedEdge = preview.getDockEdge();
                ToolbarSettingsStore.setDefaultEdge(ToolbarActivity.this, selectedEdge);
                updatePositionChips();
            }
        });

        widthBar.setMax(ToolbarSettingsStore.MAX_SIZE_DP
                - ToolbarSettingsStore.MIN_SIZE_DP);
        heightBar.setMax(ToolbarSettingsStore.MAX_SIZE_DP
                - ToolbarSettingsStore.MIN_SIZE_DP);

        SeekBar.OnSeekBarChangeListener sizeListener =
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress,
                                                  boolean fromUser) {
                        updateSizeValues();
                        preview.setToggleSize(currentWidth(), currentHeight());
                        centerPreview();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {
                        ToolbarSettingsStore.setSizeDp(ToolbarActivity.this,
                                currentWidth(), currentHeight());
                    }
                };
        widthBar.setOnSeekBarChangeListener(sizeListener);
        heightBar.setOnSeekBarChangeListener(sizeListener);

        buildColors();
        buildModes();
        buildPositions();
        buildAddressBar();
        setupTopToolbar();
        loadFromStore();

        findViewById(R.id.toolbarReset).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                ToolbarSettingsStore.reset(ToolbarActivity.this);
                loadFromStore();
                KsToast.show(ToolbarActivity.this, R.string.toolbar_reset_done);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_CUSTOMIZE);
    }

    private void loadFromStore() {
        selectedColor = ToolbarSettingsStore.getColor(this);
        selectedMode = ToolbarSettingsStore.getMode(this);
        selectedEdge = ToolbarSettingsStore.getDefaultEdge(this);

        widthBar.setProgress(ToolbarSettingsStore.getWidthDp(this)
                - ToolbarSettingsStore.MIN_SIZE_DP);
        heightBar.setProgress(ToolbarSettingsStore.getHeightDp(this)
                - ToolbarSettingsStore.MIN_SIZE_DP);
        updateSizeValues();
        updateModeChips();
        updateModeSummary();
        updateColorSwatches();
        updatePositionChips();
        addressBottom = ToolbarSettingsStore.isAddressBarBottom(this);
        updateAddressChips();
        preview.setMoveable(ToolbarSettingsStore.MODE_MOVEABLE.equals(selectedMode));

        preview.setAccentColor(selectedColor);
        preview.setToggleSize(currentWidth(), currentHeight());
        centerPreview();
        loadTopToolbar();
    }

    private void setupTopToolbar() {
        topPreview = findViewById(R.id.toolbarTopPreview);
        topPreviewLogo = findViewById(R.id.toolbarPreviewSiteLogo);
        topPreviewUrl = findViewById(R.id.toolbarPreviewUrl);
        topPreviewTabs = findViewById(R.id.toolbarPreviewTabs);
        topPreviewMenu = findViewById(R.id.toolbarPreviewMenu);
        topOpacityValue = findViewById(R.id.toolbarTopOpacityValue);
        topRadiusValue = findViewById(R.id.toolbarTopRadiusValue);
        topTintValue = findViewById(R.id.toolbarTopTintValue);
        topSheenValue = findViewById(R.id.toolbarTopSheenValue);
        topButtonRadiusValue = findViewById(R.id.toolbarButtonRadiusValue);
        topOpacityBar = findViewById(R.id.toolbarTopOpacity);
        topRadiusBar = findViewById(R.id.toolbarTopRadius);
        topTintBar = findViewById(R.id.toolbarTopTint);
        topSheenBar = findViewById(R.id.toolbarTopSheen);
        topButtonRadiusBar = findViewById(R.id.toolbarButtonRadius);
        topBordersSwitch = findViewById(R.id.toolbarTopBorders);
        topBottomAccentSwitch = findViewById(R.id.toolbarTopBottomAccent);
        showSiteLogoSwitch = findViewById(R.id.toolbarShowSiteLogo);
        showTabsButtonSwitch = findViewById(R.id.toolbarShowTabsButton);
        showMenuButtonSwitch = findViewById(R.id.toolbarShowMenuButton);

        topOpacityBar.setMax(ToolbarSettingsStore.MAX_TOP_OPACITY
                - ToolbarSettingsStore.MIN_TOP_OPACITY);
        topRadiusBar.setMax(ToolbarSettingsStore.MAX_TOP_RADIUS
                - ToolbarSettingsStore.MIN_TOP_RADIUS);
        topTintBar.setMax(ToolbarSettingsStore.MAX_TOP_TINT
                - ToolbarSettingsStore.MIN_TOP_TINT);
        topSheenBar.setMax(ToolbarSettingsStore.MAX_TOP_SHEEN
                - ToolbarSettingsStore.MIN_TOP_SHEEN);
        topButtonRadiusBar.setMax(ToolbarSettingsStore.MAX_TOP_BUTTON_RADIUS
                - ToolbarSettingsStore.MIN_TOP_BUTTON_RADIUS);

        SeekBar.OnSeekBarChangeListener styleListener =
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress,
                                                  boolean fromUser) {
                        if (!loadingTop) {
                            saveTopSettings();
                        }
                        updateTopValues();
                        updateTopPreview();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {
                        if (!loadingTop) {
                            saveTopSettings();
                        }
                    }
                };
        topOpacityBar.setOnSeekBarChangeListener(styleListener);
        topRadiusBar.setOnSeekBarChangeListener(styleListener);
        topTintBar.setOnSeekBarChangeListener(styleListener);
        topSheenBar.setOnSeekBarChangeListener(styleListener);
        topButtonRadiusBar.setOnSeekBarChangeListener(styleListener);

        CompoundButton.OnCheckedChangeListener switchListener =
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView,
                                                 boolean isChecked) {
                        if (loadingTop) {
                            return;
                        }
                        saveTopSettings();
                        updateTopPreview();
                    }
                };
        topBordersSwitch.setOnCheckedChangeListener(switchListener);
        topBottomAccentSwitch.setOnCheckedChangeListener(switchListener);
        showSiteLogoSwitch.setOnCheckedChangeListener(switchListener);
        showTabsButtonSwitch.setOnCheckedChangeListener(switchListener);
        showMenuButtonSwitch.setOnCheckedChangeListener(switchListener);
    }

    private void loadTopToolbar() {
        loadingTop = true;
        topOpacityBar.setProgress(ToolbarSettingsStore.getTopOpacity(this)
                - ToolbarSettingsStore.MIN_TOP_OPACITY);
        topRadiusBar.setProgress(ToolbarSettingsStore.getTopRadius(this)
                - ToolbarSettingsStore.MIN_TOP_RADIUS);
        topTintBar.setProgress(ToolbarSettingsStore.getTopTint(this)
                - ToolbarSettingsStore.MIN_TOP_TINT);
        topSheenBar.setProgress(ToolbarSettingsStore.getTopSheen(this)
                - ToolbarSettingsStore.MIN_TOP_SHEEN);
        topButtonRadiusBar.setProgress(ToolbarSettingsStore.getTopButtonRadius(this)
                - ToolbarSettingsStore.MIN_TOP_BUTTON_RADIUS);
        topBordersSwitch.setChecked(ToolbarSettingsStore.getTopBorders(this));
        topBottomAccentSwitch.setChecked(ToolbarSettingsStore.getTopBottomAccent(this));
        showSiteLogoSwitch.setChecked(ToolbarSettingsStore.getTopShowLogo(this));
        showTabsButtonSwitch.setChecked(ToolbarSettingsStore.getTopShowTabs(this));
        showMenuButtonSwitch.setChecked(ToolbarSettingsStore.getTopShowMenu(this));
        loadingTop = false;
        updateTopValues();
        updateTopPreview();
    }

    private void saveTopSettings() {
        ToolbarSettingsStore.setTopOpacity(this,
                topOpacityBar.getProgress() + ToolbarSettingsStore.MIN_TOP_OPACITY);
        ToolbarSettingsStore.setTopRadius(this,
                topRadiusBar.getProgress() + ToolbarSettingsStore.MIN_TOP_RADIUS);
        ToolbarSettingsStore.setTopTint(this,
                topTintBar.getProgress() + ToolbarSettingsStore.MIN_TOP_TINT);
        ToolbarSettingsStore.setTopSheen(this,
                topSheenBar.getProgress() + ToolbarSettingsStore.MIN_TOP_SHEEN);
        ToolbarSettingsStore.setTopButtonRadius(this,
                topButtonRadiusBar.getProgress()
                        + ToolbarSettingsStore.MIN_TOP_BUTTON_RADIUS);
        ToolbarSettingsStore.setTopBorders(this, topBordersSwitch.isChecked());
        ToolbarSettingsStore.setTopBottomAccent(this, topBottomAccentSwitch.isChecked());
        ToolbarSettingsStore.setTopShowLogo(this, showSiteLogoSwitch.isChecked());
        ToolbarSettingsStore.setTopShowTabs(this, showTabsButtonSwitch.isChecked());
        ToolbarSettingsStore.setTopShowMenu(this, showMenuButtonSwitch.isChecked());
    }

    private void updateTopValues() {
        topOpacityValue.setText(getString(R.string.page_style_percent_value,
                topOpacityBar.getProgress() + ToolbarSettingsStore.MIN_TOP_OPACITY));
        topRadiusValue.setText(getString(R.string.page_style_dp_value,
                topRadiusBar.getProgress() + ToolbarSettingsStore.MIN_TOP_RADIUS));
        topTintValue.setText(getString(R.string.page_style_percent_value,
                topTintBar.getProgress() + ToolbarSettingsStore.MIN_TOP_TINT));
        topSheenValue.setText(getString(R.string.page_style_percent_value,
                topSheenBar.getProgress() + ToolbarSettingsStore.MIN_TOP_SHEEN));
        topButtonRadiusValue.setText(getString(R.string.page_style_dp_value,
                topButtonRadiusBar.getProgress()
                        + ToolbarSettingsStore.MIN_TOP_BUTTON_RADIUS));
    }

    private void updateTopPreview() {
        if (topPreview == null) {
            return;
        }
        topPreview.setBackground(ToolbarStyler.toolbarBackground(this));
        topPreviewLogo.setBackground(ToolbarStyler.buttonBackground(this));
        topPreviewUrl.setBackground(ToolbarStyler.urlBarBackground(this));
        topPreviewTabs.setBackground(ToolbarStyler.tabsBackground(this));
        topPreviewMenu.setBackground(ToolbarStyler.buttonBackground(this));
        topPreviewLogo.setVisibility(showSiteLogoSwitch.isChecked()
                ? View.VISIBLE : View.GONE);
        topPreviewTabs.setVisibility(showTabsButtonSwitch.isChecked()
                ? View.VISIBLE : View.GONE);
        topPreviewMenu.setVisibility(showMenuButtonSwitch.isChecked()
                ? View.VISIBLE : View.GONE);
    }

    private int currentWidth() {
        return ToolbarSettingsStore.MIN_SIZE_DP + widthBar.getProgress();
    }

    private int currentHeight() {
        return ToolbarSettingsStore.MIN_SIZE_DP + heightBar.getProgress();
    }

    private void updateSizeValues() {
        widthValue.setText(getString(R.string.toolbar_size_value, currentWidth()));
        heightValue.setText(getString(R.string.toolbar_size_value, currentHeight()));
    }

    private void centerPreview() {
        preview.post(new Runnable() {
            @Override
            public void run() {
                preview.restorePosition(FloatingToolbarToggle.EDGE_NONE, -1f, -1f);
            }
        });
    }

    private void buildColors() {
        LinearLayout container = findViewById(R.id.toolbarColors);
        int columns = 4;
        int gap = dp(3);
        int size = dp(48);
        LinearLayout row = null;
        for (int i = 0; i < COLORS.length; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) {
                    rowParams.topMargin = gap;
                }
                container.addView(row, rowParams);
            }
            final int color = COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMargins(gap, gap, gap, gap);
            swatch.setLayoutParams(params);
            swatch.setTag(Integer.valueOf(color));
            swatch.setClickable(true);
            swatch.setFocusable(true);
            swatch.setContentDescription(getString(
                    R.string.toolbar_colour_option, i + 1));
            swatch.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    selectedColor = color;
                    ToolbarSettingsStore.setColor(ToolbarActivity.this, color);
                    updateColorSwatches();
                    preview.setAccentColor(color);
                }
            });
            if (row != null) {
                row.addView(swatch);
            }
            colorViews.add(swatch);
        }
    }

    private void updateColorSwatches() {
        for (int i = 0; i < colorViews.size(); i++) {
            View view = colorViews.get(i);
            int color = ((Integer) view.getTag()).intValue();
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(color);
            shape.setStroke(dp(color == selectedColor ? 2 : 1),
                    color == selectedColor ? 0xFFF5F5F5 : 0xFF292B30);
            view.setBackground(shape);
            view.setSelected(color == selectedColor);
        }
    }

    private void buildModes() {
        LinearLayout container = findViewById(R.id.toolbarModes);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        container.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        addModeChip(row, ToolbarSettingsStore.MODE_FIXED,
                R.string.toolbar_mode_fixed);
        addModeChip(row, ToolbarSettingsStore.MODE_MOVEABLE,
                R.string.toolbar_mode_moveable);
    }

    private void addModeChip(LinearLayout row, final String mode, int labelRes) {
        TextView chip = createChip(labelRes, dp(48));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                selectedMode = mode;
                ToolbarSettingsStore.setMode(ToolbarActivity.this, mode);
                boolean moveable = ToolbarSettingsStore.MODE_MOVEABLE.equals(mode);
                preview.setMoveable(moveable);
                if (!moveable) {
                    centerPreview();
                }
                updateModeChips();
                updateModeSummary();
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        params.setMargins(dp(2), 0, dp(2), 0);
        chip.setLayoutParams(params);
        row.addView(chip);
        modeChips.add(chip);
    }

    private void updateModeChips() {
        for (int i = 0; i < modeChips.size(); i++) {
            TextView chip = modeChips.get(i);
            boolean selected = i == 0
                    ? ToolbarSettingsStore.MODE_FIXED.equals(selectedMode)
                    : ToolbarSettingsStore.MODE_MOVEABLE.equals(selectedMode);
            chip.setSelected(selected);
            chip.setTextColor(selected
                    ? getResources().getColor(R.color.ks_on_danger)
                    : getResources().getColor(R.color.ks_text));
        }
    }

    private void updateModeSummary() {
        boolean fixed = ToolbarSettingsStore.MODE_FIXED.equals(selectedMode);
        modeSummary.setText(fixed
                ? R.string.toolbar_mode_fixed_summary
                : R.string.toolbar_mode_moveable_summary);
        if (previewHint != null) {
            previewHint.setText(fixed
                    ? R.string.toolbar_preview_hint
                    : R.string.toolbar_preview_hint_moveable);
        }
    }

    private void buildPositions() {
        LinearLayout container = findViewById(R.id.toolbarPositions);
        LinearLayout row = null;
        for (int i = 0; i < POSITION_EDGES.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) {
                    rowParams.topMargin = dp(4);
                }
                container.addView(row, rowParams);
            }
            final int edge = POSITION_EDGES[i];
            TextView chip = createChip(POSITION_LABELS[i], dp(48));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, dp(48), 1f);
            params.setMargins(dp(3), 0, dp(3), 0);
            chip.setLayoutParams(params);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    selectedEdge = edge;
                    ToolbarSettingsStore.setDefaultEdge(ToolbarActivity.this, edge);
                    ToolbarSettingsStore.savePosition(ToolbarActivity.this,
                            edge, -1f, -1f);
                    updatePositionChips();
                }
            });
            if (row != null) {
                row.addView(chip);
            }
            positionChips.add(chip);
        }
        if (row != null && POSITION_EDGES.length % 3 != 0) {
            for (int i = POSITION_EDGES.length % 3; i < 3; i++) {
                View spacer = new View(this);
                row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
    }

    private void updatePositionChips() {
        for (int i = 0; i < positionChips.size(); i++) {
            TextView chip = positionChips.get(i);
            boolean selected = POSITION_EDGES[i] == selectedEdge;
            chip.setSelected(selected);
            chip.setTextColor(selected
                    ? getResources().getColor(R.color.ks_on_danger)
                    : getResources().getColor(R.color.ks_text));
        }
    }

    private void buildAddressBar() {
        LinearLayout container = findViewById(R.id.toolbarAddressBar);
        addAddressChip(container, false, R.string.toolbar_address_bar_top);
        addAddressChip(container, true, R.string.toolbar_address_bar_bottom);
    }

    private void addAddressChip(LinearLayout container, final boolean bottom, int labelRes) {
        TextView chip = createChip(labelRes, dp(48));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        params.setMargins(dp(3), 0, dp(3), 0);
        chip.setLayoutParams(params);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                addressBottom = bottom;
                ToolbarSettingsStore.setAddressBarBottom(ToolbarActivity.this, bottom);
                updateAddressChips();
            }
        });
        container.addView(chip);
        addressChips.add(chip);
    }

    private void updateAddressChips() {
        for (int i = 0; i < addressChips.size(); i++) {
            TextView chip = addressChips.get(i);
            boolean selected = i == 0 ? !addressBottom : addressBottom;
            chip.setSelected(selected);
            chip.setTextColor(selected
                    ? getResources().getColor(R.color.ks_on_danger)
                    : getResources().getColor(R.color.ks_text));
        }
    }

    private TextView createChip(int labelRes, int height) {
        TextView chip = new TextView(this);
        chip.setText(labelRes);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        InnerPageStyler.setBackgroundResource(this, chip, R.drawable.bg_choice_chip);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setMinHeight(height);
        return chip;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
