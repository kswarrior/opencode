package com.ks.android.portal;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class InnerPageStyleActivity extends Activity {
    private View previewStage;
    private View previewHeader;
    private View previewBack;
    private View previewSearch;
    private View previewChipAll;
    private View previewChipRecent;
    private View previewCard;
    private View previewIcon;
    private View previewSecondary;
    private View previewPrimary;
    private SeekBar headerRadiusBar;
    private SeekBar cardRadiusBar;
    private SeekBar controlRadiusBar;
    private SeekBar opacityBar;
    private SeekBar glassBlurBar;
    private SeekBar glassTintBar;
    private SeekBar glassSheenBar;
    private TextView headerRadiusValue;
    private TextView cardRadiusValue;
    private TextView controlRadiusValue;
    private TextView opacityValue;
    private TextView glassBlurValue;
    private TextView glassTintValue;
    private TextView glassSheenValue;
    private TextView glassBlurNote;
    private Switch bordersSwitch;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_inner_page_style);

        ImageButton back = findViewById(R.id.innerPageStyleBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        previewStage = findViewById(R.id.innerPageStylePreviewStage);
        previewHeader = findViewById(R.id.innerPageStylePreviewHeader);
        previewBack = findViewById(R.id.innerPageStylePreviewBack);
        previewSearch = findViewById(R.id.innerPageStylePreviewSearch);
        previewChipAll = findViewById(R.id.innerPageStylePreviewChipAll);
        previewChipRecent = findViewById(R.id.innerPageStylePreviewChipRecent);
        previewCard = findViewById(R.id.innerPageStylePreviewCard);
        previewIcon = findViewById(R.id.innerPageStylePreviewIcon);
        previewSecondary = findViewById(R.id.innerPageStylePreviewSecondary);
        previewPrimary = findViewById(R.id.innerPageStylePreviewPrimary);
        InnerPageStyler.excludeSubtree(previewStage);
        previewChipAll.setSelected(true);

        headerRadiusBar = findViewById(R.id.innerPageStyleHeaderRadius);
        cardRadiusBar = findViewById(R.id.innerPageStyleCardRadius);
        controlRadiusBar = findViewById(R.id.innerPageStyleControlRadius);
        opacityBar = findViewById(R.id.innerPageStyleOpacity);
        glassBlurBar = findViewById(R.id.innerPageStyleGlassBlur);
        glassTintBar = findViewById(R.id.innerPageStyleGlassTint);
        glassSheenBar = findViewById(R.id.innerPageStyleGlassSheen);
        headerRadiusValue = findViewById(R.id.innerPageStyleHeaderRadiusValue);
        cardRadiusValue = findViewById(R.id.innerPageStyleCardRadiusValue);
        controlRadiusValue = findViewById(R.id.innerPageStyleControlRadiusValue);
        opacityValue = findViewById(R.id.innerPageStyleOpacityValue);
        glassBlurValue = findViewById(R.id.innerPageStyleGlassBlurValue);
        glassTintValue = findViewById(R.id.innerPageStyleGlassTintValue);
        glassSheenValue = findViewById(R.id.innerPageStyleGlassSheenValue);
        glassBlurNote = findViewById(R.id.innerPageStyleGlassBlurNote);
        bordersSwitch = findViewById(R.id.innerPageStyleBorders);

        headerRadiusBar.setMax(InnerPageStyleStore.MAX_RADIUS - InnerPageStyleStore.MIN_RADIUS);
        cardRadiusBar.setMax(InnerPageStyleStore.MAX_RADIUS - InnerPageStyleStore.MIN_RADIUS);
        controlRadiusBar.setMax(InnerPageStyleStore.MAX_RADIUS - InnerPageStyleStore.MIN_RADIUS);
        opacityBar.setMax(InnerPageStyleStore.MAX_OPACITY - InnerPageStyleStore.MIN_OPACITY);
        glassBlurBar.setMax(InnerPageStyleStore.MAX_GLASS_BLUR
                - InnerPageStyleStore.MIN_GLASS_BLUR);
        glassTintBar.setMax(InnerPageStyleStore.MAX_GLASS_TINT
                - InnerPageStyleStore.MIN_GLASS_TINT);
        glassSheenBar.setMax(InnerPageStyleStore.MAX_GLASS_SHEEN
                - InnerPageStyleStore.MIN_GLASS_SHEEN);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            glassBlurNote.setVisibility(View.GONE);
        } else {
            glassBlurBar.setEnabled(false);
            glassBlurBar.setAlpha(0.4f);
        }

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
        headerRadiusBar.setOnSeekBarChangeListener(seekListener);
        cardRadiusBar.setOnSeekBarChangeListener(seekListener);
        controlRadiusBar.setOnSeekBarChangeListener(seekListener);
        opacityBar.setOnSeekBarChangeListener(seekListener);
        glassBlurBar.setOnSeekBarChangeListener(seekListener);
        glassTintBar.setOnSeekBarChangeListener(seekListener);
        glassSheenBar.setOnSeekBarChangeListener(seekListener);

        bordersSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (loading) {
                    return;
                }
                saveValues();
                updatePreview();
            }
        });

        findViewById(R.id.innerPageStyleReset).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                InnerPageStyleStore.reset(InnerPageStyleActivity.this);
                loadValues();
                InnerPageStyler.refresh(InnerPageStyleActivity.this);
                KsToast.show(InnerPageStyleActivity.this, R.string.inner_page_style_reset_done);
            }
        });

        loadValues();
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_CUSTOMIZE);
        loadValues();
    }

    private void loadValues() {
        loading = true;
        headerRadiusBar.setProgress(
                InnerPageStyleStore.getHeaderRadius(this) - InnerPageStyleStore.MIN_RADIUS);
        cardRadiusBar.setProgress(
                InnerPageStyleStore.getCardRadius(this) - InnerPageStyleStore.MIN_RADIUS);
        controlRadiusBar.setProgress(
                InnerPageStyleStore.getControlRadius(this) - InnerPageStyleStore.MIN_RADIUS);
        opacityBar.setProgress(
                InnerPageStyleStore.getOpacity(this) - InnerPageStyleStore.MIN_OPACITY);
        glassBlurBar.setProgress(
                InnerPageStyleStore.getGlassBlur(this) - InnerPageStyleStore.MIN_GLASS_BLUR);
        glassTintBar.setProgress(
                InnerPageStyleStore.getGlassTint(this) - InnerPageStyleStore.MIN_GLASS_TINT);
        glassSheenBar.setProgress(
                InnerPageStyleStore.getGlassSheen(this) - InnerPageStyleStore.MIN_GLASS_SHEEN);
        bordersSwitch.setChecked(InnerPageStyleStore.getBorders(this));
        loading = false;
        updatePreview();
    }

    private void saveValues() {
        InnerPageStyleStore.setHeaderRadius(this,
                headerRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS);
        InnerPageStyleStore.setCardRadius(this,
                cardRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS);
        InnerPageStyleStore.setControlRadius(this,
                controlRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS);
        InnerPageStyleStore.setOpacity(this,
                opacityBar.getProgress() + InnerPageStyleStore.MIN_OPACITY);
        InnerPageStyleStore.setGlassBlur(this,
                glassBlurBar.getProgress() + InnerPageStyleStore.MIN_GLASS_BLUR);
        InnerPageStyleStore.setGlassTint(this,
                glassTintBar.getProgress() + InnerPageStyleStore.MIN_GLASS_TINT);
        InnerPageStyleStore.setGlassSheen(this,
                glassSheenBar.getProgress() + InnerPageStyleStore.MIN_GLASS_SHEEN);
        InnerPageStyleStore.setBorders(this, bordersSwitch.isChecked());
        InnerPageStyler.refresh(this);
    }

    private void updatePreview() {
        int headerRadius = headerRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS;
        int cardRadius = cardRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS;
        int controlRadius = controlRadiusBar.getProgress() + InnerPageStyleStore.MIN_RADIUS;
        int opacity = opacityBar.getProgress() + InnerPageStyleStore.MIN_OPACITY;
        int glassBlur = glassBlurBar.getProgress() + InnerPageStyleStore.MIN_GLASS_BLUR;
        int glassTint = glassTintBar.getProgress() + InnerPageStyleStore.MIN_GLASS_TINT;
        int glassSheen = glassSheenBar.getProgress() + InnerPageStyleStore.MIN_GLASS_SHEEN;
        boolean borders = bordersSwitch.isChecked();

        headerRadiusValue.setText(getString(R.string.page_style_dp_value, headerRadius));
        cardRadiusValue.setText(getString(R.string.page_style_dp_value, cardRadius));
        controlRadiusValue.setText(getString(R.string.page_style_dp_value, controlRadius));
        opacityValue.setText(getString(R.string.page_style_percent_value, opacity));
        glassBlurValue.setText(getString(R.string.page_style_dp_value, glassBlur));
        glassTintValue.setText(getString(R.string.page_style_percent_value, glassTint));
        glassSheenValue.setText(getString(R.string.page_style_percent_value, glassSheen));

        InnerPageStyler.Style style = new InnerPageStyler.Style(
                headerRadius, cardRadius, controlRadius, opacity, borders,
                glassBlur, glassTint, glassSheen);
        setPreviewBackground(previewHeader, R.drawable.bg_header_glass, style);
        setPreviewBackground(previewBack, R.drawable.bg_toolbar_button, style);
        setPreviewBackground(previewSearch, R.drawable.bg_url_bar, style);
        setPreviewBackground(previewChipAll, R.drawable.bg_choice_chip, style);
        setPreviewBackground(previewChipRecent, R.drawable.bg_choice_chip, style);
        setPreviewBackground(previewCard, R.drawable.bg_download_item, style);
        setPreviewBackground(previewIcon, R.drawable.bg_file_icon, style);
        setPreviewBackground(previewSecondary, R.drawable.bg_secondary_button, style);
        setPreviewBackground(previewPrimary, R.drawable.bg_primary_button, style);
        previewChipAll.setSelected(true);
        previewChipRecent.setSelected(false);
    }

    private void setPreviewBackground(View view, int kind, InnerPageStyler.Style style) {
        view.setBackground(InnerPageStyler.buildBackground(this, kind, style));
    }
}
