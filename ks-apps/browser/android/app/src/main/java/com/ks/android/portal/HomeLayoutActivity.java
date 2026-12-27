package com.ks.android.portal;

import android.content.Intent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

public class HomeLayoutActivity extends ToggleSettingsActivity {
    private OctagonBoxView showHeaderBox;
    private OctagonBoxView showLogoBox;
    private OctagonBoxView showWordmarkBox;
    private OctagonBoxView glowBox;
    private OctagonBoxView orbsBox;
    private OctagonBoxView beamBox;
    private OctagonBoxView haloBox;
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

        showHeaderBox = findViewById(R.id.pageStyleShowHeader);
        showLogoBox = findViewById(R.id.pageStyleShowLogo);
        showWordmarkBox = findViewById(R.id.pageStyleShowWordmark);
        glowBox = findViewById(R.id.pageStyleGlow);
        orbsBox = findViewById(R.id.pageStyleOrbs);
        beamBox = findViewById(R.id.pageStyleBeam);
        haloBox = findViewById(R.id.pageStyleHalo);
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

        View.OnClickListener toggleListener = new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (loading) {
                    return;
                }
                OctagonBoxView box = (OctagonBoxView) view;
                box.setChecked(!box.isChecked());
                saveValues();
                updateValues();
            }
        };
        showHeaderBox.setOnClickListener(toggleListener);
        showLogoBox.setOnClickListener(toggleListener);
        showWordmarkBox.setOnClickListener(toggleListener);
        glowBox.setOnClickListener(toggleListener);
        orbsBox.setOnClickListener(toggleListener);
        beamBox.setOnClickListener(toggleListener);
        haloBox.setOnClickListener(toggleListener);

        SeekBar.OnSeekBarChangeListener seekListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!loading) {
                    saveValues();
                }
                updateValues();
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
                updateValues();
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
        showHeaderBox.setChecked(PageStyleStore.getShowHeader(this));
        showLogoBox.setChecked(PageStyleStore.getShowLogo(this));
        showWordmarkBox.setChecked(PageStyleStore.getShowWordmark(this));
        glowBox.setChecked(PageStyleStore.getGlow(this));
        orbsBox.setChecked(PageStyleStore.getOrbs(this));
        beamBox.setChecked(PageStyleStore.getBeam(this));
        haloBox.setChecked(PageStyleStore.getHalo(this));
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
        updateValues();
    }

    private void saveValues() {
        PageStyleStore.setShowHeader(this, showHeaderBox.isChecked());
        PageStyleStore.setShowLogo(this, showLogoBox.isChecked());
        PageStyleStore.setShowWordmark(this, showWordmarkBox.isChecked());
        PageStyleStore.setGlow(this, glowBox.isChecked());
        PageStyleStore.setOrbs(this, orbsBox.isChecked());
        PageStyleStore.setBeam(this, beamBox.isChecked());
        PageStyleStore.setHalo(this, haloBox.isChecked());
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

    private void updateValues() {
        int logoScale = logoScaleBar.getProgress() + PageStyleStore.MIN_LOGO_SCALE;
        int radius = radiusBar.getProgress() + PageStyleStore.MIN_RADIUS;
        int tileSize = tileSizeBar.getProgress() + PageStyleStore.MIN_TILE_SIZE;
        int glassOpacity = glassOpacityBar.getProgress() + PageStyleStore.MIN_GLASS;
        int glassTint = glassTintBar.getProgress() + PageStyleStore.MIN_TINT;
        int glassSheen = glassSheenBar.getProgress() + PageStyleStore.MIN_SHEEN;
        int glassBlur = glassBlurBar.getProgress() + PageStyleStore.MIN_BLUR;

        logoScaleValue.setText(getString(R.string.page_style_percent_value, logoScale));
        radiusValue.setText(getString(R.string.page_style_dp_value, radius));
        tileSizeValue.setText(getString(R.string.page_style_percent_value, tileSize));
        glassOpacityValue.setText(getString(R.string.page_style_percent_value, glassOpacity));
        glassTintValue.setText(getString(R.string.page_style_percent_value, glassTint));
        glassSheenValue.setText(getString(R.string.page_style_percent_value, glassSheen));
        glassBlurValue.setText(getString(R.string.page_style_dp_value, glassBlur));
    }
}
