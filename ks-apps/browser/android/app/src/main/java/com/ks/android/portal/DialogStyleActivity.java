package com.ks.android.portal;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class DialogStyleActivity extends Activity {
    private View previewScrim;
    private View previewSheet;
    private FrameLayout previewStage;
    private TextView dimValue;
    private TextView blurValue;
    private TextView sizeValue;
    private TextView shapeValue;
    private TextView glassOpacityValue;
    private TextView glassTintValue;
    private TextView glassSheenValue;
    private SeekBar dimBar;
    private SeekBar blurBar;
    private SeekBar sizeBar;
    private SeekBar shapeBar;
    private SeekBar glassOpacityBar;
    private SeekBar glassTintBar;
    private SeekBar glassSheenBar;
    private Switch bordersSwitch;
    private boolean loading;

    private static final int SIZE_MIN = DialogStyleStore.MIN_SIZE;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dialog_style);

        ImageButton back = findViewById(R.id.dialogStyleBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        previewStage = findViewById(R.id.dialogStylePreviewStage);
        InnerPageStyler.excludeSubtree(previewStage);
        previewScrim = findViewById(R.id.dialogStylePreviewScrim);
        previewSheet = findViewById(R.id.dialogStylePreviewSheet);
        dimValue = findViewById(R.id.dialogStyleDimValue);
        blurValue = findViewById(R.id.dialogStyleBlurValue);
        sizeValue = findViewById(R.id.dialogStyleSizeValue);
        shapeValue = findViewById(R.id.dialogStyleShapeValue);
        glassOpacityValue = findViewById(R.id.dialogStyleGlassOpacityValue);
        glassTintValue = findViewById(R.id.dialogStyleGlassTintValue);
        glassSheenValue = findViewById(R.id.dialogStyleGlassSheenValue);
        dimBar = findViewById(R.id.dialogStyleDim);
        blurBar = findViewById(R.id.dialogStyleBlur);
        sizeBar = findViewById(R.id.dialogStyleSize);
        shapeBar = findViewById(R.id.dialogStyleShape);
        glassOpacityBar = findViewById(R.id.dialogStyleGlassOpacity);
        glassTintBar = findViewById(R.id.dialogStyleGlassTint);
        glassSheenBar = findViewById(R.id.dialogStyleGlassSheen);
        bordersSwitch = findViewById(R.id.dialogStyleBorders);

        dimBar.setMax(DialogStyleStore.MAX_DIM - DialogStyleStore.MIN_DIM);
        blurBar.setMax(DialogStyleStore.MAX_BLUR - DialogStyleStore.MIN_BLUR);
        sizeBar.setMax(DialogStyleStore.MAX_SIZE - DialogStyleStore.MIN_SIZE);
        shapeBar.setMax(DialogStyleStore.MAX_SHAPE - DialogStyleStore.MIN_SHAPE);
        glassOpacityBar.setMax(DialogStyleStore.MAX_GLASS - DialogStyleStore.MIN_GLASS);
        glassTintBar.setMax(DialogStyleStore.MAX_TINT - DialogStyleStore.MIN_TINT);
        glassSheenBar.setMax(DialogStyleStore.MAX_SHEEN - DialogStyleStore.MIN_SHEEN);

        TextView blurNote = findViewById(R.id.dialogStyleBlurNote);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurNote.setVisibility(View.GONE);
        } else {
            blurBar.setEnabled(false);
            blurBar.setAlpha(0.4f);
        }

        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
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
        dimBar.setOnSeekBarChangeListener(listener);
        blurBar.setOnSeekBarChangeListener(listener);
        sizeBar.setOnSeekBarChangeListener(listener);
        shapeBar.setOnSeekBarChangeListener(listener);
        glassOpacityBar.setOnSeekBarChangeListener(listener);
        glassTintBar.setOnSeekBarChangeListener(listener);
        glassSheenBar.setOnSeekBarChangeListener(listener);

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

        findViewById(R.id.dialogStyleReset).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                DialogStyleStore.reset(DialogStyleActivity.this);
                loadValues();
                KsToast.show(DialogStyleActivity.this, R.string.dialog_style_reset_done);
            }
        });

        previewStage.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                updatePreview();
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
        dimBar.setProgress(DialogStyleStore.getDim(this) - DialogStyleStore.MIN_DIM);
        blurBar.setProgress(DialogStyleStore.getBlur(this) - DialogStyleStore.MIN_BLUR);
        sizeBar.setProgress(DialogStyleStore.getSize(this) - DialogStyleStore.MIN_SIZE);
        shapeBar.setProgress(DialogStyleStore.getShape(this) - DialogStyleStore.MIN_SHAPE);
        glassOpacityBar.setProgress(
                DialogStyleStore.getGlassOpacity(this) - DialogStyleStore.MIN_GLASS);
        glassTintBar.setProgress(
                DialogStyleStore.getTint(this) - DialogStyleStore.MIN_TINT);
        glassSheenBar.setProgress(
                DialogStyleStore.getSheen(this) - DialogStyleStore.MIN_SHEEN);
        bordersSwitch.setChecked(DialogStyleStore.getBorders(this));
        loading = false;
        updatePreview();
    }

    private void saveValues() {
        DialogStyleStore.setDim(this,
                dimBar.getProgress() + DialogStyleStore.MIN_DIM);
        DialogStyleStore.setBlur(this,
                blurBar.getProgress() + DialogStyleStore.MIN_BLUR);
        DialogStyleStore.setSize(this,
                sizeBar.getProgress() + DialogStyleStore.MIN_SIZE);
        DialogStyleStore.setShape(this,
                shapeBar.getProgress() + DialogStyleStore.MIN_SHAPE);
        DialogStyleStore.setGlassOpacity(this,
                glassOpacityBar.getProgress() + DialogStyleStore.MIN_GLASS);
        DialogStyleStore.setTint(this,
                glassTintBar.getProgress() + DialogStyleStore.MIN_TINT);
        DialogStyleStore.setSheen(this,
                glassSheenBar.getProgress() + DialogStyleStore.MIN_SHEEN);
        DialogStyleStore.setBorders(this, bordersSwitch.isChecked());
    }

    private void updatePreview() {
        int dim = dimBar.getProgress() + DialogStyleStore.MIN_DIM;
        int blur = blurBar.getProgress() + DialogStyleStore.MIN_BLUR;
        int size = sizeBar.getProgress() + SIZE_MIN;
        int shape = shapeBar.getProgress() + DialogStyleStore.MIN_SHAPE;
        int glassOpacity = glassOpacityBar.getProgress() + DialogStyleStore.MIN_GLASS;
        int glassTint = glassTintBar.getProgress() + DialogStyleStore.MIN_TINT;
        int glassSheen = glassSheenBar.getProgress() + DialogStyleStore.MIN_SHEEN;
        boolean borders = bordersSwitch.isChecked();

        dimValue.setText(getString(R.string.dialog_style_percent_value, dim));
        blurValue.setText(getString(R.string.dialog_style_dp_value, blur));
        sizeValue.setText(getString(R.string.dialog_style_percent_value, size));
        shapeValue.setText(getString(R.string.dialog_style_dp_value, shape));
        glassOpacityValue.setText(
                getString(R.string.dialog_style_percent_value, glassOpacity));
        glassTintValue.setText(getString(R.string.dialog_style_percent_value, glassTint));
        glassSheenValue.setText(getString(R.string.dialog_style_percent_value, glassSheen));
        previewScrim.setAlpha(dim / 100f);
        previewSheet.setBackground(DialogStyle.buildSheet(this, shape, glassOpacity,
                glassTint, glassSheen, borders));
        previewSheet.setClipToOutline(true);

        int stageWidth = previewStage.getWidth();
        if (stageWidth <= 0) {
            stageWidth = getResources().getDisplayMetrics().widthPixels - dp(28);
        }
        int available = Math.max(1, stageWidth - dp(24));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) previewSheet.getLayoutParams();
        int newWidth = Math.max(dp(180), Math.round(available * size / 100f));
        if (params.width != newWidth) {
            params.width = newWidth;
            previewSheet.setLayoutParams(params);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
