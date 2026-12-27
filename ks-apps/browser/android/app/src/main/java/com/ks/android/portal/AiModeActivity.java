package com.ks.android.portal;

import android.app.Activity;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

public class AiModeActivity extends Activity {
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_mode);

        ImageButton back = findViewById(R.id.aiModeBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        list = findViewById(R.id.aiModeList);
        String current = AiModeEngine.getKey(this);
        LayoutInflater inflater = LayoutInflater.from(this);
        String[] keys = AiModeEngine.keys();
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            View row = inflater.inflate(R.layout.item_search_engine, list, false);
            TextView name = row.findViewById(R.id.engineName);
            TextView url = row.findViewById(R.id.engineUrl);
            View selectedBox = row.findViewById(R.id.engineSelectedBox);
            boolean selected = key.equals(current);
            name.setText(AiModeEngine.labelRes(key));
            url.setText(AiModeEngine.url(key));
            selectedBox.setVisibility(selected ? View.VISIBLE : View.GONE);
            InnerPageStyler.setBackgroundResource(this, row,
                    selected
                            ? R.drawable.bg_settings_row_accent
                            : R.drawable.bg_settings_row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    AiModeEngine.setKey(AiModeActivity.this, key);
                    finish();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                params.topMargin = Math.round(10
                        * getResources().getDisplayMetrics().density);
            }
            list.addView(row, params);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_SETTINGS);
    }
}
