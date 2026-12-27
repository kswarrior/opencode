package com.ks.android.portal;

import android.content.Intent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class HomeLayoutActivity extends ToggleSettingsActivity {
    private View previewGlow;
    private View previewOrb;
    private View previewBeam;
    private View previewHalo;
    private LinearLayout previewWordmark;
    private View previewLogoWrap;
    private ImageView previewLogo;
    private LinearLayout previewSearch;
    private TextView previewTitle;
    private TextView previewTagline;
    private View previewTile1;
    private View previewTile2;
    private View previewTile3;
    private View previewTileIcon1;
    private View previewTileIcon2;
    private View previewTileIcon3;
    private Switch showHeaderSwitch;
    private Switch showLogoSwitch;
    private Switch showWordmarkSwitch;
    private Switch glowSwitch;
    private Switch orbsSwitch;
    private Switch beamSwitch;
    private Switch haloSwitch;
    private EditText titleInput;
    private EditText taglineInput;
    private SeekBar logoScaleBar;
    private SeekBar radiusBar;
    private SeekBar tileSizeBar;
    private SeekBar glassOpacityBar;
    private SeekBar glassTintBar;
    private SeekBar glassSheenBar;
    private SeekBar glassBlurBar;
    private TextView logoScaleValue;
    private TextView radiusValue;
    private TextView tileSizeValue;
    private TextView glassOpacityValue;
    private TextView glassTintValue;
    private TextView glassSheenValue;
    private TextView glassBlurValue;
    private boolean loading;

    @Override
    protected String backgroundTarget() {
        return BackgroundStore.TARGET_CUSTOMIZE;
    }

    @Override
    protected int pageTitleRes() {
        return R.string.home_layout;
    }

    @Override
    protected void buildSettings() {
        addSection(R.string.home_layout_section,
                new ToggleSetting(R.string.home_show_top_sites,
                        R.string.home_show_top_sites_summary,
                        HomeLayoutStore.KEY_SHOW_TOP, true),
                new ToggleSetting(R.string.home_show_bookmarks,
                        R.string.home_show_bookmarks_summary,
                        HomeLayoutStore.KEY_SHOW_BOOKMARKS, true),
                new ToggleSetting(R.string.home_show_recents,
                        R.string.home_show_recents_summary,
                        HomeLayoutStore.KEY_SHOW_RECENTS, true));
        addAction(R.string.home_layout_section, R.string.home_custom_url,
                R.string.home_custom_url_summary, new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        promptHomeUrl();
                    }
                });
        addAction(R.string.home_layout_section, R.string.home_top_sites,
                R.string.home_top_sites_summary, new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        startActivity(new Intent(HomeLayoutActivity.this,
                                TopSitesActivity.class));
                    }
                });
        setupPageStyle();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadValues();
    }

    private void setupPageStyle() {
        View content = LayoutInflater.from(this)
                .inflate(R.layout.view_page_style_content, settingsList(), false);
        settingsList().addView(content);

        previewGlow = findViewById(R.id.pageStylePreviewGlow);
        previewOrb = findViewById(R.id.pageStylePreviewOrb);
        previewBeam = findViewById(R.id.pageStylePreviewBeam);
        previewHalo = findViewById(R.id.pageStylePreviewHalo);
        previewWordmark = findViewById(R.id.pageStylePreviewWordmark);
        previewLogoWrap = findViewById(R.id.pageStylePreviewLogoWrap);
        previewLogo = findViewById(R.id.pageStylePreviewLogo);
        previewSearch = findViewById(R.id.pageStylePreviewSearch);
        previewTitle = findViewById(R.id.pageStylePreviewTitle);
        previewTagline = findViewById(R.id.pageStylePreviewTagline);
        previewTile1 = findViewById(R.id.pageStylePreviewTile1);
        previewTile2 = findViewById(R.id.pageStylePreviewTile2);
        previewTile3 = findViewById(R.id.pageStylePreviewTile3);
        previewTileIcon1 = findViewById(R.id.pageStylePreviewTileIcon1);
        previewTileIcon2 = findViewById(R.id.pageStylePreviewTileIcon2);
        previewTileIcon3 = findViewById(R.id.pageStylePreviewTileIcon3);

        showHeaderSwitch = findViewById(R.id.pageStyleShowHeader);
        showLogoSwitch = findViewById(R.id.pageStyleShowLogo);
        showWordmarkSwitch = findViewById(R.id.pageStyleShowWordmark);
        glowSwitch = findViewById(R.id.pageStyleGlow);
        orbsSwitch = findViewById(R.id.pageStyleOrbs);
        beamSwitch = findViewById(R.id.pageStyleBeam);
        haloSwitch = findViewById(R.id.pageStyleHalo);
        titleInput = findViewById(R.id.pageStyleTitleInput);
        taglineInput = findViewById(R.id.pageStyleTaglineInput);
        logoScaleBar = findViewById(R.id.pageStyleLogoScale);
        radiusBar = findViewById(R.id.pageStyleRadius);
        tileSizeBar = findViewById(R.id.pageStyleTileSize);
        glassOpacityBar = findViewById(R.id.pageStyleGlassOpacity);
        glassTintBar = findViewById(R.id.pageStyleGlassTint);
        glassSheenBar = findViewById(R.id.pageStyleGlassSheen);
        glassBlurBar = findViewById(R.id.pageStyleGlassBlur);
        logoScaleValue = findViewById(R.id.pageStyleLogoScaleValue);
        radiusValue = findViewById(R.id.pageStyleRadiusValue);
        tileSizeValue = findViewById(R.id.pageStyleTileSizeValue);
        glassOpacityValue = findViewById(R.id.pageStyleGlassOpacityValue);
        glassTintValue = findViewById(R.id.pageStyleGlassTintValue);
        glassSheenValue = findViewById(R.id.pageStyleGlassSheenValue);
        glassBlurValue = findViewById(R.id.pageStyleGlassBlurValue);

        logoScaleBar.setMax(PageStyleStore.MAX_LOGO_SCALE - PageStyleStore.MIN_LOGO_SCALE);
        radiusBar.setMax(PageStyleStore.MAX_RADIUS - PageStyleStore.MIN_RADIUS);
        tileSizeBar.setMax(PageStyleStore.MAX_TILE_SIZE - PageStyleStore.MIN_TILE_SIZE);
        glassOpacityBar.setMax(PageStyleStore.MAX_GLASS - PageStyleStore.MIN_GLASS);
        glassTintBar.setMax(PageStyleStore.MAX_TINT - PageStyleStore.MIN_TINT);
        glassSheenBar.setMax(PageStyleStore.MAX_SHEEN - PageStyleStore.MIN_SHEEN);
        glassBlurBar.setMax(PageStyleStore.MAX_BLUR - PageStyleStore.MIN_BLUR);

        CompoundButton.OnCheckedChangeListener toggleListener =
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (loading) {
                            return;
                        }
                        saveValues();
                        updatePreview();
                    }
                };
        showHeaderSwitch.setOnCheckedChangeListener(toggleListener);
        showLogoSwitch.setOnCheckedChangeListener(toggleListener);
        showWordmarkSwitch.setOnCheckedChangeListener(toggleListener);
        glowSwitch.setOnCheckedChangeListener(toggleListener);
        orbsSwitch.setOnCheckedChangeListener(toggleListener);
        beamSwitch.setOnCheckedChangeListener(toggleListener);
        haloSwitch.setOnCheckedChangeListener(toggleListener);

        SeekBar.OnSeekBarChangeListener seekListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!loading) {
                    saveValues();
                }
                updatePreview();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!loading) {
                    saveValues();
                }
            }
        };
        logoScaleBar.setOnSeekBarChangeListener(seekListener);
        radiusBar.setOnSeekBarChangeListener(seekListener);
        tileSizeBar.setOnSeekBarChangeListener(seekListener);
        glassOpacityBar.setOnSeekBarChangeListener(seekListener);
        glassTintBar.setOnSeekBarChangeListener(seekListener);
        glassSheenBar.setOnSeekBarChangeListener(seekListener);
        glassBlurBar.setOnSeekBarChangeListener(seekListener);

        TextWatcher textWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (loading) {
                    return;
                }
                saveValues();
                updatePreview();
            }
        };
        titleInput.addTextChangedListener(textWatcher);
        taglineInput.addTextChangedListener(textWatcher);

        findViewById(R.id.pageStyleReset).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                PageStyleStore.reset(HomeLayoutActivity.this);
                loadValues();
                KsToast.show(HomeLayoutActivity.this, R.string.page_style_reset_done);
            }
        });
    }

    private void promptHomeUrl() {
        String initial = HomeLayoutStore.hasCustomHome(this)
                ? getSharedPreferences(SearchEngine.PREFS, MODE_PRIVATE)
                .getString(HomeLayoutStore.KEY_HOME_URL, "") : "";
        KsDialog.input(this, R.string.home_custom_url, initial,
                R.string.home_custom_url_hint, R.string.search_engine_save,
                InputType.TYPE_TEXT_VARIATION_URI, new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String value) {
                        if (!HomeLayoutStore.setHomeUrl(HomeLayoutActivity.this, value)) {
                            KsToast.show(HomeLayoutActivity.this,
                                    R.string.home_custom_url_error);
                            return false;
                        }
                        return true;
                    }
                });
    }

    private void loadValues() {
        if (showHeaderSwitch == null) {
            return;
        }
        loading = true;
        showHeaderSwitch.setChecked(PageStyleStore.getShowHeader(this));
        showLogoSwitch.setChecked(PageStyleStore.getShowLogo(this));
        showWordmarkSwitch.setChecked(PageStyleStore.getShowWordmark(this));
        glowSwitch.setChecked(PageStyleStore.getGlow(this));
        orbsSwitch.setChecked(PageStyleStore.getOrbs(this));
        beamSwitch.setChecked(PageStyleStore.getBeam(this));
        haloSwitch.setChecked(PageStyleStore.getHalo(this));
        titleInput.setText(PageStyleStore.getTitle(this));
        taglineInput.setText(PageStyleStore.getTagline(this));
        logoScaleBar.setProgress(PageStyleStore.getLogoScale(this) - PageStyleStore.MIN_LOGO_SCALE);
        radiusBar.setProgress(PageStyleStore.getRadius(this) - PageStyleStore.MIN_RADIUS);
        tileSizeBar.setProgress(PageStyleStore.getTileSize(this) - PageStyleStore.MIN_TILE_SIZE);
        glassOpacityBar.setProgress(
                PageStyleStore.getGlassOpacity(this) - PageStyleStore.MIN_GLASS);
        glassTintBar.setProgress(PageStyleStore.getTint(this) - PageStyleStore.MIN_TINT);
        glassSheenBar.setProgress(PageStyleStore.getSheen(this) - PageStyleStore.MIN_SHEEN);
        glassBlurBar.setProgress(PageStyleStore.getBlur(this) - PageStyleStore.MIN_BLUR);
        loading = false;
        updatePreview();
    }

    private void saveValues() {
        PageStyleStore.setShowHeader(this, showHeaderSwitch.isChecked());
        PageStyleStore.setShowLogo(this, showLogoSwitch.isChecked());
        PageStyleStore.setShowWordmark(this, showWordmarkSwitch.isChecked());
        PageStyleStore.setGlow(this, glowSwitch.isChecked());
        PageStyleStore.setOrbs(this, orbsSwitch.isChecked());
        PageStyleStore.setBeam(this, beamSwitch.isChecked());
        PageStyleStore.setHalo(this, haloSwitch.isChecked());
        PageStyleStore.setTitle(this, titleInput.getText().toString());
        PageStyleStore.setTagline(this, taglineInput.getText().toString());
        PageStyleStore.setLogoScale(this,
                logoScaleBar.getProgress() + PageStyleStore.MIN_LOGO_SCALE);
        PageStyleStore.setRadius(this, radiusBar.getProgress() + PageStyleStore.MIN_RADIUS);
        PageStyleStore.setTileSize(this, tileSizeBar.getProgress() + PageStyleStore.MIN_TILE_SIZE);
        PageStyleStore.setGlassOpacity(this,
                glassOpacityBar.getProgress() + PageStyleStore.MIN_GLASS);
        PageStyleStore.setTint(this, glassTintBar.getProgress() + PageStyleStore.MIN_TINT);
        PageStyleStore.setSheen(this, glassSheenBar.getProgress() + PageStyleStore.MIN_SHEEN);
        PageStyleStore.setBlur(this, glassBlurBar.getProgress() + PageStyleStore.MIN_BLUR);
    }

    private void updatePreview() {
        boolean showHeader = showHeaderSwitch.isChecked();
        boolean showLogo = showLogoSwitch.isChecked();
        boolean showWordmark = showWordmarkSwitch.isChecked();
        int logoScale = logoScaleBar.getProgress() + PageStyleStore.MIN_LOGO_SCALE;
        int radius = radiusBar.getProgress() + PageStyleStore.MIN_RADIUS;
        int tileSize = tileSizeBar.getProgress() + PageStyleStore.MIN_TILE_SIZE;
        int glassOpacity = glassOpacityBar.getProgress() + PageStyleStore.MIN_GLASS;
        int glassTint = glassTintBar.getProgress() + PageStyleStore.MIN_TINT;
        int glassSheen = glassSheenBar.getProgress() + PageStyleStore.MIN_SHEEN;
        int glassBlur = glassBlurBar.getProgress() + PageStyleStore.MIN_BLUR;

        previewGlow.setVisibility(glowSwitch.isChecked() ? View.VISIBLE : View.GONE);
        previewOrb.setVisibility(orbsSwitch.isChecked() ? View.VISIBLE : View.GONE);
        previewBeam.setVisibility(beamSwitch.isChecked() ? View.VISIBLE : View.GONE);
        previewWordmark.setVisibility(showHeader && showWordmark ? View.VISIBLE : View.GONE);
        boolean logoVisible = showHeader && showLogo;
        previewLogoWrap.setVisibility(logoVisible ? View.VISIBLE : View.GONE);
        previewHalo.setVisibility(logoVisible && haloSwitch.isChecked()
                ? View.VISIBLE : View.GONE);

        String customTitle = titleInput.getText().toString().trim();
        previewTitle.setText(customTitle.isEmpty()
                ? getString(R.string.app_name) : customTitle);
        String customTagline = taglineInput.getText().toString().trim();
        previewTagline.setText(customTagline.isEmpty()
                ? getString(R.string.page_style_default_tagline) : customTagline);

        logoScaleValue.setText(getString(R.string.page_style_percent_value, logoScale));
        radiusValue.setText(getString(R.string.page_style_dp_value, radius));
        tileSizeValue.setText(getString(R.string.page_style_percent_value, tileSize));
        glassOpacityValue.setText(getString(R.string.page_style_percent_value, glassOpacity));
        glassTintValue.setText(getString(R.string.page_style_percent_value, glassTint));
        glassSheenValue.setText(getString(R.string.page_style_percent_value, glassSheen));
        glassBlurValue.setText(getString(R.string.page_style_dp_value, glassBlur));

        int logoSize = Math.max(dp(24), Math.round(dp(56) * logoScale / 100f));
        setViewSize(previewLogo, logoSize, logoSize);
        int haloSize = logoSize + dp(12);
        setViewSize(previewHalo, haloSize, haloSize);

        previewSearch.setBackground(makeGlass(
                dp(Math.min(20, radius)), glassOpacity, glassTint, glassSheen));
        previewSearch.setPadding(dp(10), 0, dp(10), 0);
        int chipRadius = Math.min(dp(18), dp(radius));
        TextView previewChipAi = findViewById(R.id.pageStylePreviewChipAi);
        TextView previewChipIncognito = findViewById(R.id.pageStylePreviewChipIncognito);
        previewChipAi.setBackground(makeGlass(chipRadius,
                glassOpacity, glassTint, glassSheen));
        previewChipIncognito.setBackground(makeGlass(chipRadius,
                glassOpacity, glassTint, glassSheen));

        int tileWidth = Math.max(dp(28), Math.round(dp(56) * tileSize / 100f));
        int tileHeight = Math.max(dp(32), Math.round(dp(64) * tileSize / 100f));
        int iconBox = Math.max(dp(18), Math.round(dp(34) * tileSize / 100f));
        int tileRadius = Math.min(dp(18), Math.round(dp(radius) * 0.55f));

        View[] tiles = {previewTile1, previewTile2, previewTile3};
        View[] icons = {previewTileIcon1, previewTileIcon2, previewTileIcon3};
        for (int i = 0; i < tiles.length; i++) {
            setViewSize(tiles[i], tileWidth, tileHeight);
            setViewSize(icons[i], iconBox, iconBox);
            icons[i].setBackground(makeGlass(tileRadius,
                    glassOpacity, glassTint, glassSheen));
        }
    }

    private GlassDrawable makeGlass(int radiusPx, int opacity, int tint, int sheen) {
        return new GlassDrawable(0xFF1E2128, 0x33FFFFFF, radiusPx,
                opacity, tint, sheen, Math.max(1f, dp(1)), true);
    }

    private void setViewSize(View view, int width, int height) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params.width == width && params.height == height) {
            return;
        }
        params.width = width;
        params.height = height;
        view.setLayoutParams(params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
