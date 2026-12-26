package com.ks.android.portal;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

public class CustomizeActivity extends Activity {
    private TextView backgroundValue;
    private TextView toolbarValue;
    private TextView pageStyleValue;
    private TextView innerPageStyleValue;
    private TextView dialogsValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_customize);

        ImageButton back = findViewById(R.id.customizeBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        backgroundValue = findViewById(R.id.customizeBackgroundValue);
        findViewById(R.id.customizeBackground).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, BackgroundActivity.class));
            }
        });

        toolbarValue = findViewById(R.id.customizeToolbarValue);
        findViewById(R.id.customizeToolbar).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, ToolbarActivity.class));
            }
        });
        pageStyleValue = findViewById(R.id.customizePageStyleValue);
        findViewById(R.id.customizePageStyle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, PageStyleActivity.class));
            }
        });
        innerPageStyleValue = findViewById(R.id.customizeInnerPageStyleValue);
        findViewById(R.id.customizeInnerPageStyle).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, InnerPageStyleActivity.class));
            }
        });
        dialogsValue = findViewById(R.id.customizeDialogsValue);
        findViewById(R.id.customizeDialogs).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, DialogStyleActivity.class));
            }
        });
        findViewById(R.id.customizeGestures).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, GestureActivity.class));
            }
        });
        findViewById(R.id.customizeHomeLayout).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(CustomizeActivity.this, HomeLayoutActivity.class));
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        backgroundValue.setText(BackgroundStore.summary(this));
        toolbarValue.setText(ToolbarSettingsStore.summary(this));
        pageStyleValue.setText(PageStyleStore.summary(this));
        innerPageStyleValue.setText(InnerPageStyleStore.summary(this));
        dialogsValue.setText(DialogStyleStore.summary(this));
        BackgroundManager.apply(this, BackgroundStore.TARGET_CUSTOMIZE);
    }
}
