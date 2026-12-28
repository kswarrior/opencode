package com.ks.android.portal;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

public class AboutActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        ImageButton back = findViewById(R.id.aboutBack);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });

        TextView version = findViewById(R.id.aboutVersionTag);
        version.setText(getString(R.string.about_version_tag, AppInfo.versionName(this)));

        bindLink(R.id.aboutWebsite, R.string.about_link_website, R.drawable.ic_globe,
                R.string.about_url_website, new int[]{
                        resolveColor(R.color.brand_website_dark),
                        resolveColor(R.color.brand_website),
                        resolveColor(R.color.brand_website_light)});
        bindLink(R.id.aboutDiscord, R.string.about_link_discord, R.drawable.ic_discord,
                R.string.about_url_discord, new int[]{
                        resolveColor(R.color.brand_discord_dark),
                        resolveColor(R.color.brand_discord),
                        resolveColor(R.color.brand_discord_light)});
        bindLink(R.id.aboutYoutube, R.string.about_link_youtube, R.drawable.ic_youtube,
                R.string.about_url_youtube, new int[]{
                        resolveColor(R.color.brand_youtube_dark),
                        resolveColor(R.color.brand_youtube),
                        resolveColor(R.color.brand_youtube_light)});
        bindLink(R.id.aboutInstagram, R.string.about_link_instagram, R.drawable.ic_instagram,
                R.string.about_url_instagram, new int[]{
                        resolveColor(R.color.brand_instagram_yellow),
                        resolveColor(R.color.brand_instagram_orange),
                        resolveColor(R.color.brand_instagram_pink),
                        resolveColor(R.color.brand_instagram_purple),
                        resolveColor(R.color.brand_instagram_blue)});

        TextView markdown = findViewById(R.id.aboutMarkdown);
        markdown.setText(MarkdownRenderer.render(this, getString(R.string.about_markdown)));
        markdown.setMovementMethod(LinkMovementMethod.getInstance());
    }

    private void bindLink(int viewId, int labelRes, int iconRes, int urlRes, int[] colors) {
        OctagonIconView button = findViewById(viewId);
        if (button == null) {
            return;
        }
        CharSequence label = getString(labelRes);
        OctagonButtons.apply(button, label, iconRes);
        button.setBorderHidden(true);
        button.setFillColors(colors);
        button.setContentColor(resolveColor(R.color.brand_on_color));
        final String url = getString(urlRes);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openUrl(url);
            }
        });
    }

    private int resolveColor(int colorRes) {
        return getResources().getColor(colorRes);
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.no_app_found);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_SETTINGS);
    }
}
