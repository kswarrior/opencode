package com.ks.android.files;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.VideoView;

/**
 * Lightweight in-app video player. VideoView handles decoding and playback,
 * MediaController provides seek/play/pause controls, and tapping the video
 * toggles the controls. No external app is launched.
 */
public class KsFilesVideoActivity extends Activity {
    private VideoView video;
    private MediaController controller;
    private int resumePosition = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        video = new VideoView(this);
        controller = new MediaController(this);
        controller.setAnchorView(video);
        video.setMediaController(controller);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        root.addView(video, params);
        setContentView(root);

        video.setOnPreparedListener(mp -> {
            if (resumePosition > 0) {
                video.seekTo(resumePosition);
            }
            video.start();
        });
        video.setOnCompletionListener(mp -> finish());
        video.setOnErrorListener((mp, what, extra) -> {
            finish();
            return true;
        });
        root.setOnClickListener(v -> toggleControls());

        Intent intent = getIntent();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null) {
            finish();
            return;
        }
        video.setVideoURI(uri);
        video.requestFocus();
    }

    private void toggleControls() {
        if (controller == null) {
            return;
        }
        if (controller.isShowing()) {
            controller.hide();
        } else {
            controller.show(3000);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (video != null) {
            resumePosition = video.getCurrentPosition();
            if (video.isPlaying()) {
                video.pause();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (video != null && resumePosition > 0 && !video.isPlaying()) {
            video.seekTo(resumePosition);
        }
    }

    @Override
    protected void onDestroy() {
        if (video != null) {
            video.stopPlayback();
        }
        super.onDestroy();
    }
}
