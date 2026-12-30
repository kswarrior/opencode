package com.ks.android.files;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.Random;

/**
 * Foreground music player for KS Files.
 *
 * Playback lives in a service so it keeps running when the activity is closed
 * or swiped away from recents. The notification and MediaSession expose basic
 * transport controls on the lock screen and in the notification shade.
 */
public class KsFilesPlayerService extends Service {
    private static final String TAG = "KSFilesPlayer";
    private static final String CHANNEL_ID = "ks_files_music";
    private static final int NOTIFICATION_ID = 4201;
    private static final String PREFS = "ks_files_player";
    private static final String PREF_SHUFFLE = "shuffle";
    private static final String PREF_LOOP = "loop";
    private static final String PREF_BACKGROUND = "background";
    private static final String PREF_QUEUE = "queue";
    private static final String PREF_INDEX = "index";
    private static final String PREF_ASKED_NOTIFICATIONS = "asked_notifications";
    private static final char SEP = '\u001f';

    private static final int STATUS_STOPPED = 0;
    private static final int STATUS_LOADING = 1;
    private static final int STATUS_PLAYING = 2;
    private static final int STATUS_PAUSED = 3;

    private static final String ACTION_START = "com.ks.android.files.player.START";
    private static final String ACTION_TOGGLE = "com.ks.android.files.player.TOGGLE";
    private static final String ACTION_NEXT = "com.ks.android.files.player.NEXT";
    private static final String ACTION_PREV = "com.ks.android.files.player.PREV";
    private static final String ACTION_STOP = "com.ks.android.files.player.STOP";
    private static final String EXTRA_PATHS = "paths";
    private static final String EXTRA_INDEX = "index";

    private static volatile KsFilesPlayerService sInstance;
    private static volatile String sState = "";
    private static volatile String sError = "";
    private static boolean sPrefShuffle = false;
    private static int sPrefLoop = 0;
    private static boolean sPrefBackground = true;

    private MediaPlayer mPlayer;
    private boolean mPrepared = false;
    private boolean mPendingPlay = false;
    private int mPendingSeek = -1;
    private int mStatus = STATUS_STOPPED;
    private final ArrayList<String> mQueue = new ArrayList<>();
    private int mIndex = 0;
    private int mDuration = 0;
    private int mPosition = 0;
    private boolean mShuffle = false;
    private int mLoop = 0;
    private boolean mBackground = true;
    private String mTitle = "";
    private String mArtist = "";
    private String mPath = "";
    private String mFolder = "";
    private Bitmap mArtwork;
    private int mErrorSkips = 0;

    private AudioManager mAudioManager;
    private AudioFocusRequest mFocusRequest;
    private boolean mResumeOnFocusGain = false;
    private MediaSession mMediaSession;
    private NotificationManager mNotificationManager;
    private SharedPreferences mPrefs;
    private boolean mForeground = false;
    private boolean mNoisyRegistered = false;

    private final BroadcastReceiver mNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                if (mStatus == STATUS_PLAYING) {
                    pausePlayback(false);
                }
            }
        }
    };

    // ------------------------------------------------------------ static API

    public static void init(Context context) {
        loadPrefs(context);
        if (sState == null || sState.isEmpty()) {
            sState = buildIdleState();
        }
    }

    public static void requestNotificationPermission(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 33) {
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (!(context instanceof Activity)) {
            return;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(PREF_ASKED_NOTIFICATIONS, false)) {
            return;
        }
        prefs.edit().putBoolean(PREF_ASKED_NOTIFICATIONS, true).apply();
        try {
            ((Activity) context).requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4202);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not request notification permission", e);
        }
    }

    public static void start(Context context, String[] paths, int index) {
        if (context == null || paths == null || paths.length == 0) {
            return;
        }
        init(context);
        Intent intent = new Intent(context, KsFilesPlayerService.class).setAction(ACTION_START);
        intent.putExtra(EXTRA_PATHS, paths);
        intent.putExtra(EXTRA_INDEX, Math.max(0, Math.min(index, paths.length - 1)));
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not start player service", e);
            sError = "Could not start music playback";
        }
    }

    public static void toggle(Context context) {
        sendControl(context, ACTION_TOGGLE);
    }

    public static void next(Context context) {
        sendControl(context, ACTION_NEXT);
    }

    public static void previous(Context context) {
        sendControl(context, ACTION_PREV);
    }

    public static void seekTo(Context context, int positionMs) {
        KsFilesPlayerService inst = sInstance;
        if (inst != null && context != null) {
            if (inst.mPrepared) {
                inst.seekToInternal(Math.max(0, positionMs));
            } else {
                inst.mPendingSeek = Math.max(0, positionMs);
                inst.mPosition = Math.max(0, positionMs);
                inst.publishState();
                inst.updateMediaSession();
            }
        }
    }

    public static void stop(Context context) {
        sendControl(context, ACTION_STOP);
    }

    public static void setShuffle(Context context, boolean enabled) {
        loadPrefs(context);
        sPrefShuffle = enabled;
        savePref(context, PREF_SHUFFLE, enabled);
        KsFilesPlayerService inst = sInstance;
        if (inst != null) {
            inst.mShuffle = enabled;
            inst.publishState();
        } else {
            sState = buildIdleState();
        }
    }

    public static void setLoop(Context context, int mode) {
        loadPrefs(context);
        int clamped = Math.max(0, Math.min(2, mode));
        sPrefLoop = clamped;
        savePref(context, PREF_LOOP, clamped);
        KsFilesPlayerService inst = sInstance;
        if (inst != null) {
            inst.mLoop = clamped;
            inst.publishState();
        } else {
            sState = buildIdleState();
        }
    }

    public static void setBackground(Context context, boolean enabled) {
        loadPrefs(context);
        sPrefBackground = enabled;
        savePref(context, PREF_BACKGROUND, enabled);
        KsFilesPlayerService inst = sInstance;
        if (inst != null) {
            inst.mBackground = enabled;
            inst.publishState();
        } else {
            sState = buildIdleState();
        }
    }

    /** Pauses playback when the app goes to the background and background play is off. */
    public static void onAppBackgrounded(Context context) {
        KsFilesPlayerService inst = sInstance;
        if (inst == null || inst.mBackground) {
            return;
        }
        if (inst.mStatus == STATUS_LOADING) {
            inst.mPendingPlay = false;
        } else if (inst.mStatus == STATUS_PLAYING) {
            inst.pausePlayback(true);
        }
    }

    public static String getState() {
        KsFilesPlayerService inst = sInstance;
        if (inst != null) {
            inst.publishState();
            return sState;
        }
        return (sState == null || sState.isEmpty()) ? buildIdleState() : sState;
    }

    public static String takeError() {
        String error = sError;
        sError = "";
        return error;
    }

    private static void sendControl(Context context, String action) {
        // UI commands originate on the main thread in the same process, so
        // drive the live service instance directly. Notification actions go
        // through onStartCommand because they may wake a stopped service.
        KsFilesPlayerService inst = sInstance;
        if (inst == null) {
            return;
        }
        if (ACTION_STOP.equals(action)) {
            inst.finishPlayback();
            return;
        }
        if (ACTION_TOGGLE.equals(action)) {
            inst.togglePlayback();
        } else if (ACTION_NEXT.equals(action)) {
            inst.mErrorSkips = 0;
            inst.skipNext(false);
        } else if (ACTION_PREV.equals(action)) {
            inst.mErrorSkips = 0;
            inst.skipPrevious();
        } else {
            return;
        }
        inst.ensureForeground();
    }

    private static void loadPrefs(Context context) {
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sPrefShuffle = prefs.getBoolean(PREF_SHUFFLE, false);
        sPrefLoop = Math.max(0, Math.min(2, prefs.getInt(PREF_LOOP, 0)));
        sPrefBackground = prefs.getBoolean(PREF_BACKGROUND, true);
    }

    private static void savePref(Context context, String key, boolean value) {
        if (context == null) {
            return;
        }
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(key, value).apply();
    }

    private static void savePref(Context context, String key, int value) {
        if (context == null) {
            return;
        }
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(key, value).apply();
    }

    private static String buildIdleState() {
        StringBuilder sb = new StringBuilder();
        sb.append(STATUS_STOPPED).append(SEP)
                .append(0).append(SEP)
                .append(0).append(SEP)
                .append(0).append(SEP)
                .append(0).append(SEP)
                .append(sPrefLoop).append(SEP)
                .append(sPrefShuffle ? 1 : 0).append(SEP)
                .append(sPrefBackground ? 1 : 0).append(SEP)
                .append("").append(SEP)
                .append("").append(SEP)
                .append("").append(SEP)
                .append("");
        return sb.toString();
    }

    // ------------------------------------------------------------ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        mPrefs = getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadPrefs(this);
        mShuffle = sPrefShuffle;
        mLoop = sPrefLoop;
        mBackground = sPrefBackground;
        mAudioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        mNotificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        createNotificationChannel();
        createMediaSession();
        registerNoisyReceiver();
        publishState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            if (restoreSavedQueue()) {
                mShuffle = sPrefShuffle;
                mLoop = sPrefLoop;
                mBackground = sPrefBackground;
                prepareCurrent(false, false);
                ensureForeground();
                return START_STICKY;
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        if (ACTION_START.equals(action)) {
            if (!handleStart(intent)) {
                finishPlayback();
                return START_NOT_STICKY;
            }
            ensureForeground();
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            finishPlayback();
            return START_NOT_STICKY;
        }
        if (mQueue.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            togglePlayback();
        } else if (ACTION_NEXT.equals(action)) {
            mErrorSkips = 0;
            skipNext(false);
        } else if (ACTION_PREV.equals(action)) {
            mErrorSkips = 0;
            skipPrevious();
        }
        ensureForeground();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // With background playback disabled, closing the app stops playback.
        if (!mBackground) {
            finishPlayback();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        releasePlayer();
        abandonAudioFocus();
        unregisterNoisyReceiver();
        if (mMediaSession != null) {
            try {
                mMediaSession.setActive(false);
                mMediaSession.release();
            } catch (RuntimeException e) {
                Log.w(TAG, "MediaSession release failed", e);
            }
            mMediaSession = null;
        }
        if (mForeground) {
            stopForegroundCompat();
        }
        if (sInstance == this) {
            sInstance = null;
            sState = buildIdleState();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------ playback

    private boolean handleStart(Intent intent) {
        String[] paths = intent.getStringArrayExtra(EXTRA_PATHS);
        if (paths == null || paths.length == 0) {
            return false;
        }
        mQueue.clear();
        for (String path : paths) {
            if (path != null && !path.isEmpty()) {
                mQueue.add(path);
            }
        }
        if (mQueue.isEmpty()) {
            return false;
        }
        int requested = intent.getIntExtra(EXTRA_INDEX, 0);
        mIndex = Math.max(0, Math.min(requested, mQueue.size() - 1));
        mShuffle = sPrefShuffle;
        mLoop = sPrefLoop;
        mBackground = sPrefBackground;
        mErrorSkips = 0;
        mResumeOnFocusGain = false;
        prepareCurrent(true, true);
        return true;
    }

    private void prepareCurrent(boolean autoPlay, boolean persist) {
        if (mQueue.isEmpty()) {
            return;
        }
        if (mIndex < 0 || mIndex >= mQueue.size()) {
            mIndex = 0;
        }
        releasePlayer();
        mPrepared = false;
        mPendingPlay = autoPlay;
        mPendingSeek = -1;
        mPosition = 0;
        mStatus = STATUS_LOADING;
        loadMetadata(mQueue.get(mIndex));
        if (persist) {
            saveQueue();
        }
        if (mMediaSession != null) {
            mMediaSession.setActive(true);
        }
        publishState();
        updateMediaSession();
        updateNotification();

        final MediaPlayer player = new MediaPlayer();
        mPlayer = player;
        try {
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(mQueue.get(mIndex));
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    if (mp != mPlayer) {
                        return;
                    }
                    mPrepared = true;
                    int duration = mp.getDuration();
                    if (duration > 0) {
                        mDuration = duration;
                    }
                    if (mPendingSeek >= 0) {
                        int target = mPendingSeek;
                        mPendingSeek = -1;
                        try {
                            mp.seekTo(target);
                        } catch (RuntimeException e) {
                            Log.w(TAG, "Seek after prepare failed", e);
                        }
                        mPosition = target;
                    }
                    if (mPendingPlay) {
                        if (requestAudioFocus()) {
                            try {
                                mp.start();
                                mStatus = STATUS_PLAYING;
                            } catch (RuntimeException e) {
                                mStatus = STATUS_PAUSED;
                                Log.w(TAG, "Start failed", e);
                            }
                        } else {
                            mStatus = STATUS_PAUSED;
                        }
                    } else {
                        mStatus = STATUS_PAUSED;
                    }
                    mResumeOnFocusGain = false;
                    publishState();
                    updateMediaSession();
                    updateNotification();
                }
            });
            player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    if (mp != mPlayer) {
                        return;
                    }
                    mPosition = mDuration;
                    if (mLoop == 2) {
                        try {
                            mp.seekTo(0);
                            mPosition = 0;
                            if (requestAudioFocus()) {
                                mp.start();
                                mStatus = STATUS_PLAYING;
                            } else {
                                mStatus = STATUS_PAUSED;
                            }
                            publishState();
                            updateMediaSession();
                            updateNotification();
                        } catch (RuntimeException e) {
                            handlePlaybackError();
                        }
                    } else if (!skipNext(true)) {
                        finishPlayback();
                    }
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    if (mp == mPlayer) {
                        Log.w(TAG, "MediaPlayer error " + what + "/" + extra);
                        handlePlaybackError();
                    }
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "Could not prepare track", e);
            handlePlaybackError();
        }
    }

    private void handlePlaybackError() {
        sError = "Couldn't play this track";
        if (mQueue.size() > 1 && mErrorSkips < mQueue.size() - 1) {
            mErrorSkips++;
            if (skipNext(false)) {
                return;
            }
        }
        finishPlayback();
    }

    private void togglePlayback() {
        if (mQueue.isEmpty()) {
            return;
        }
        if (!mPrepared) {
            mPendingPlay = !mPendingPlay;
            return;
        }
        if (mStatus == STATUS_PLAYING) {
            pausePlayback(true);
        } else {
            startPlayback();
        }
    }

    private void startPlayback() {
        if (mPlayer == null || !mPrepared) {
            if (!mQueue.isEmpty()) {
                prepareCurrent(true, true);
            }
            return;
        }
        if (!requestAudioFocus()) {
            return;
        }
        try {
            mPlayer.start();
            mStatus = STATUS_PLAYING;
            mResumeOnFocusGain = false;
        } catch (RuntimeException e) {
            Log.w(TAG, "Start playback failed", e);
            return;
        }
        publishState();
        updateMediaSession();
        updateNotification();
    }

    private void pausePlayback(boolean abandonFocus) {
        if (mPlayer != null && mPrepared) {
            try {
                if (mPlayer.isPlaying()) {
                    mPlayer.pause();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Pause failed", e);
            }
        }
        mPendingPlay = false;
        mStatus = STATUS_PAUSED;
        if (abandonFocus) {
            abandonAudioFocus();
            mResumeOnFocusGain = false;
        }
        currentPosition();
        publishState();
        updateMediaSession();
        updateNotification();
    }

    private boolean skipNext(boolean automatic) {
        if (mQueue.isEmpty()) {
            return false;
        }
        int next;
        if (mShuffle && mQueue.size() > 1) {
            Random random = new Random();
            next = mIndex;
            for (int tries = 0; tries < 12 && next == mIndex; tries++) {
                next = random.nextInt(mQueue.size());
            }
        } else if (mIndex + 1 < mQueue.size()) {
            next = mIndex + 1;
        } else if (!automatic || mLoop == 1) {
            next = 0;
        } else {
            return false;
        }
        mIndex = next;
        prepareCurrent(true, true);
        return true;
    }

    private void skipPrevious() {
        if (mQueue.isEmpty()) {
            return;
        }
        if (mPrepared && currentPosition() > 3000) {
            seekToInternal(0);
            return;
        }
        int prev;
        if (mShuffle && mQueue.size() > 1) {
            Random random = new Random();
            prev = mIndex;
            for (int tries = 0; tries < 12 && prev == mIndex; tries++) {
                prev = random.nextInt(mQueue.size());
            }
        } else if (mIndex > 0) {
            prev = mIndex - 1;
        } else {
            prev = mQueue.size() - 1;
        }
        mIndex = prev;
        prepareCurrent(true, true);
    }

    private void seekToInternal(int positionMs) {
        int target = Math.max(0, positionMs);
        if (mDuration > 0) {
            target = Math.min(target, mDuration);
        }
        if (mPlayer != null && mPrepared) {
            try {
                mPlayer.seekTo(target);
            } catch (RuntimeException e) {
                Log.w(TAG, "Seek failed", e);
            }
        }
        mPosition = target;
        publishState();
        updateMediaSession();
    }

    private int currentPosition() {
        if (mPlayer != null && mPrepared) {
            try {
                int pos = mPlayer.getCurrentPosition();
                if (pos >= 0) {
                    mPosition = pos;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return mPosition;
    }

    private void releasePlayer() {
        if (mPlayer != null) {
            try {
                mPlayer.reset();
            } catch (RuntimeException ignored) {
            }
            try {
                mPlayer.release();
            } catch (RuntimeException ignored) {
            }
            mPlayer = null;
        }
        mPrepared = false;
    }

    private void finishPlayback() {
        releasePlayer();
        abandonAudioFocus();
        mQueue.clear();
        mIndex = 0;
        mDuration = 0;
        mPosition = 0;
        mTitle = "";
        mArtist = "";
        mPath = "";
        mFolder = "";
        mArtwork = null;
        mStatus = STATUS_STOPPED;
        mPendingPlay = false;
        mPendingSeek = -1;
        mErrorSkips = 0;
        mResumeOnFocusGain = false;
        clearSavedQueue();
        if (mMediaSession != null) {
            try {
                mMediaSession.setActive(false);
            } catch (RuntimeException ignored) {
            }
        }
        publishState();
        updateMediaSession();
        stopForegroundCompat();
        stopSelf();
    }

    // ------------------------------------------------------------ metadata

    private void loadMetadata(String path) {
        mPath = path;
        File file = new File(path);
        String filename = file.getName();
        if (filename.isEmpty()) {
            filename = path;
        }
        mTitle = filename;
        mArtist = "";
        mDuration = 0;
        mFolder = file.getParent() != null ? file.getParent() : "";
        mArtwork = null;

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(path);
            String title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (artist == null || artist.trim().isEmpty()) {
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            }
            String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (title != null && !title.trim().isEmpty()) {
                mTitle = title.trim();
            }
            if (artist != null && !artist.trim().isEmpty()) {
                mArtist = artist.trim();
            }
            if (duration != null) {
                try {
                    mDuration = Math.max(0, Integer.parseInt(duration));
                } catch (NumberFormatException ignored) {
                }
            }
            byte[] art = retriever.getEmbeddedPicture();
            if (art != null && art.length > 0) {
                mArtwork = decodeArtwork(art);
            }
        } catch (Exception e) {
            Log.w(TAG, "Metadata read failed", e);
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static Bitmap decodeArtwork(byte[] art) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(art, 0, art.length, bounds);
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            int sample = 1;
            while (width / sample > 512 || height / sample > 512) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(art, 0, art.length, options);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ state sync

    private void publishState() {
        if (mStatus == STATUS_PLAYING || mStatus == STATUS_PAUSED) {
            currentPosition();
        }
        StringBuilder sb = new StringBuilder();
        sb.append(mStatus).append(SEP)
                .append(Math.max(0, mPosition)).append(SEP)
                .append(Math.max(0, mDuration)).append(SEP)
                .append(mIndex).append(SEP)
                .append(mQueue.size()).append(SEP)
                .append(mLoop).append(SEP)
                .append(mShuffle ? 1 : 0).append(SEP)
                .append(mBackground ? 1 : 0).append(SEP)
                .append(clean(mTitle)).append(SEP)
                .append(clean(mArtist)).append(SEP)
                .append(clean(mPath)).append(SEP)
                .append(clean(mFolder));
        sState = sb.toString();
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        return value.replace(SEP, ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private void saveQueue() {
        if (mPrefs == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (String path : mQueue) {
            array.put(path);
        }
        mPrefs.edit()
                .putString(PREF_QUEUE, array.toString())
                .putInt(PREF_INDEX, mIndex)
                .apply();
    }

    private void clearSavedQueue() {
        if (mPrefs == null) {
            return;
        }
        mPrefs.edit().remove(PREF_QUEUE).remove(PREF_INDEX).apply();
    }

    private boolean restoreSavedQueue() {
        if (mPrefs == null) {
            return false;
        }
        String raw = mPrefs.getString(PREF_QUEUE, "");
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        try {
            JSONArray array = new JSONArray(raw);
            mQueue.clear();
            for (int i = 0; i < array.length(); i++) {
                String path = array.optString(i, "");
                if (!path.isEmpty() && new File(path).isFile()) {
                    mQueue.add(path);
                }
            }
            if (mQueue.isEmpty()) {
                return false;
            }
            int index = mPrefs.getInt(PREF_INDEX, 0);
            mIndex = Math.max(0, Math.min(index, mQueue.size() - 1));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ audio focus

    private boolean requestAudioFocus() {
        if (mAudioManager == null) {
            return true;
        }
        if (mFocusRequest == null) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            mFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                        @Override
                        public void onAudioFocusChange(int focusChange) {
                            handleAudioFocusChange(focusChange);
                        }
                    })
                    .build();
        }
        return mAudioManager.requestAudioFocus(mFocusRequest)
                == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (mAudioManager != null && mFocusRequest != null) {
            try {
                mAudioManager.abandonAudioFocusRequest(mFocusRequest);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void handleAudioFocusChange(int focusChange) {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                mResumeOnFocusGain = false;
                mPendingPlay = false;
                if (mStatus == STATUS_PLAYING) {
                    pausePlayback(true);
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                mResumeOnFocusGain = mStatus == STATUS_PLAYING;
                if (mStatus == STATUS_PLAYING) {
                    pausePlayback(false);
                } else if (mStatus == STATUS_LOADING) {
                    mPendingPlay = false;
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (mPlayer != null) {
                    try {
                        mPlayer.setVolume(0.2f, 0.2f);
                    } catch (RuntimeException ignored) {
                    }
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (mPlayer != null) {
                    try {
                        mPlayer.setVolume(1.0f, 1.0f);
                    } catch (RuntimeException ignored) {
                    }
                }
                if (mResumeOnFocusGain && mStatus == STATUS_PAUSED) {
                    mResumeOnFocusGain = false;
                    startPlayback();
                }
                break;
            default:
                break;
        }
    }

    private void registerNoisyReceiver() {
        if (mNoisyRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(mNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(mNoisyReceiver, filter);
            }
            mNoisyRegistered = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Noisy receiver registration failed", e);
        }
    }

    private void unregisterNoisyReceiver() {
        if (!mNoisyRegistered) {
            return;
        }
        try {
            unregisterReceiver(mNoisyReceiver);
        } catch (RuntimeException ignored) {
        }
        mNoisyRegistered = false;
    }

    // ------------------------------------------------------------ media session

    private void createMediaSession() {
        mMediaSession = new MediaSession(this, "KSFilesMusic");
        mMediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                startPlayback();
            }

            @Override
            public void onPause() {
                pausePlayback(true);
            }

            @Override
            public void onSkipToNext() {
                mErrorSkips = 0;
                skipNext(false);
            }

            @Override
            public void onSkipToPrevious() {
                mErrorSkips = 0;
                skipPrevious();
            }

            @Override
            public void onSeekTo(long pos) {
                int target = (int) Math.max(0, Math.min(Integer.MAX_VALUE, pos));
                if (mPrepared) {
                    seekToInternal(target);
                } else {
                    mPendingSeek = target;
                    mPosition = target;
                    publishState();
                }
            }

            @Override
            public void onStop() {
                finishPlayback();
            }
        });
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            PendingIntent content = PendingIntent.getActivity(
                    this, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            mMediaSession.setSessionActivity(content);
        }
        mMediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    }

    private void updateMediaSession() {
        if (mMediaSession == null) {
            return;
        }
        int playbackState;
        switch (mStatus) {
            case STATUS_PLAYING:
                playbackState = PlaybackState.STATE_PLAYING;
                break;
            case STATUS_PAUSED:
                playbackState = PlaybackState.STATE_PAUSED;
                break;
            case STATUS_LOADING:
                playbackState = PlaybackState.STATE_BUFFERING;
                break;
            default:
                playbackState = PlaybackState.STATE_STOPPED;
                break;
        }
        float speed = mStatus == STATUS_PLAYING ? 1.0f : 0.0f;
        long position = (mStatus == STATUS_PLAYING || mStatus == STATUS_PAUSED)
                ? Math.max(0, currentPosition()) : Math.max(0, mPosition);
        PlaybackState.Builder builder = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY
                        | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(playbackState, position, speed);
        mMediaSession.setPlaybackState(builder.build());

        if (!mQueue.isEmpty() && !mTitle.isEmpty()) {
            MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, mTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            mArtist.isEmpty() ? "Unknown artist" : mArtist)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(0, mDuration));
            if (mArtwork != null) {
                metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, mArtwork);
            }
            mMediaSession.setMetadata(metadata.build());
        }
    }

    // ------------------------------------------------------------ notification

    private void createNotificationChannel() {
        if (mNotificationManager == null || Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Music playback", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Music player controls");
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        channel.enableVibration(false);
        channel.setSound(null, null);
        mNotificationManager.createNotificationChannel(channel);
    }

    private int smallIconId() {
        int id = getResources().getIdentifier("ic_music_note", "drawable", getPackageName());
        return id != 0 ? id : android.R.drawable.ic_media_play;
    }

    private PendingIntent actionIntent(String action) {
        Intent intent = new Intent(this, KsFilesPlayerService.class).setAction(action);
        return PendingIntent.getService(
                this, action.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        String title = mTitle.isEmpty() ? "KS Files Music" : mTitle;
        String text;
        if (mStatus == STATUS_LOADING) {
            text = mArtist.isEmpty() ? "Loading…" : mArtist;
        } else if (!mArtist.isEmpty()) {
            text = mArtist;
        } else {
            text = mTitle.isEmpty() ? "Nothing playing" : "Unknown artist";
        }
        boolean playing = mStatus == STATUS_PLAYING || mStatus == STATUS_LOADING;
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(smallIconId())
                .setContentTitle(title)
                .setContentText(text)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(playing)
                .setDeleteIntent(actionIntent(ACTION_STOP))
                .addAction(android.R.drawable.ic_media_previous, "Previous",
                        actionIntent(ACTION_PREV))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play", actionIntent(ACTION_TOGGLE))
                .addAction(android.R.drawable.ic_media_next, "Next",
                        actionIntent(ACTION_NEXT))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop",
                        actionIntent(ACTION_STOP));

        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent content = PendingIntent.getActivity(
                    this, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.setContentIntent(content);
        }
        if (mArtwork != null) {
            builder.setLargeIcon(mArtwork);
        }
        if (mMediaSession != null) {
            builder.setStyle(new Notification.MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2)
                    .setMediaSession(mMediaSession.getSessionToken()));
        }
        return builder.build();
    }

    private void ensureForeground() {
        Notification notification = buildNotification();
        if (mForeground) {
            if (mNotificationManager != null) {
                mNotificationManager.notify(NOTIFICATION_ID, notification);
            }
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            mForeground = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "startForeground failed", e);
            sError = "Could not start background playback";
        }
    }

    private void updateNotification() {
        if (!mForeground || mNotificationManager == null) {
            return;
        }
        try {
            mNotificationManager.notify(NOTIFICATION_ID, buildNotification());
        } catch (RuntimeException e) {
            Log.w(TAG, "Notification update failed", e);
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (RuntimeException ignored) {
        }
        mForeground = false;
        if (mNotificationManager != null) {
            try {
                mNotificationManager.cancel(NOTIFICATION_ID);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
