package com.ks.android.portal;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslCertificate;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.security.KeyChain;
import android.security.KeyChainAliasCallback;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.webkit.ClientCertRequest;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URLEncoder;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ListPopupWindow;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public class MainActivity extends Activity {
    public static final String EXTRA_OPEN_URL = "com.ks.android.portal.extra.OPEN_URL";
    public static final String EXTRA_OPEN_NEW_TAB =
            "com.ks.android.portal.extra.OPEN_NEW_TAB";
    public static final String EXTRA_OPEN_PRIVATE =
            "com.ks.android.portal.extra.OPEN_PRIVATE";
    static final String HOME_URL = "file:///android_asset/portal.html";
    private static final String ACTION_NEW_TAB = "com.ks.android.portal.NEW_TAB";
    private static final String ACTION_NEW_PRIVATE_TAB = "com.ks.android.portal.NEW_PRIVATE_TAB";
    private static final String ACTION_SEARCH = "com.ks.android.portal.SEARCH";
    private static final String ACTION_DOWNLOADS = "com.ks.android.portal.DOWNLOADS";
    private static final String ACTION_MEDIA_PLAY = "com.ks.android.portal.MEDIA_PLAY";
    private static final String ACTION_MEDIA_PAUSE = "com.ks.android.portal.MEDIA_PAUSE";
    private static final String ACTION_MEDIA_STOP = "com.ks.android.portal.MEDIA_STOP";
    private static final String MEDIA_CHANNEL = "ks_media_playback";
    private static final String LOGIN_PROMPT_PREFIX = "__ks_login__";
    private static final int MEDIA_NOTIFICATION_ID = 4301;
    private static final int REQUEST_WRITE_STORAGE = 2001;

    private TabManager tabManager;
    private final Map<Integer, WebView> tabViews = new HashMap<Integer, WebView>();
    private WebView webView;
    private FrameLayout webContainer;
    private ProgressBar progressBar;
    private View toolbarContainer;
    private View toolbarBar;
    private FloatingToolbarToggle toolbarToggle;
    private TextView tabsButton;
    private ImageButton menuButton;
    private ImageButton mediaButton;
    private VideoSourceSheet videoSourceSheet;
    private final Handler mediaHandler = new Handler(Looper.getMainLooper());
    private boolean mediaUpdatePosted;
    private boolean mediaButtonVisible;
    private ImageView siteLogo;
    private FaviconLoader faviconLoader;
    private View urlBarContainer;
    private EditText urlBar;
    private ImageButton urlCopyButton;
    private ImageButton urlClearButton;
    private boolean urlBarSearchMode;
    private View findBar;
    private EditText findInput;
    private TextView findCount;
    private WebView findTarget;
    private volatile String currentUrl = HOME_URL;
    private volatile boolean launchLoaderPending = true;
    private int lastActiveTabId = -1;
    private int toolbarHeight;
    private boolean toolbarTargetVisible;
    private boolean toolbarAvailable;
    private boolean toolbarCollapsed;
    private boolean toolbarAtBottom;
    private boolean adBlockEnabledOnResume;
    private boolean adBlockCosmeticOnResume;
    private long adBlockEngineVersionOnResume;
    private String pendingDownloadUrl;
    private String pendingDownloadUserAgent;
    private String pendingDownloadDisposition;
    private String pendingDownloadMime;
    private long pendingDownloadLength;
    private String pendingDownloadReferer;
    private String backgroundCacheKey = "";
    private String backgroundCacheJson = "{}";
    private final Set<Integer> privateTabs =
            Collections.synchronizedSet(new HashSet<Integer>());
    private SharedPreferences settingsPrefs;
    private UpdateManager updateManager;
    private UpdateManager.Listener updateListener;
    private final Object loginPromptLock = new Object();
    private final Object notificationPromptLock = new Object();
    private final Map<String, Long> notificationPromptTimes =
            new HashMap<String, Long>();
    private String lastLoginKey = "";
    private long lastLoginTime;
    private boolean loginDialogVisible;
    private final Map<WebView, String> secureFallbacks = new HashMap<WebView, String>();
    private final Map<WebView, View> errorOverlays = new HashMap<WebView, View>();
    private final Set<WebView> cacheBypassReloads =
            Collections.newSetFromMap(new WeakHashMap<WebView, Boolean>());
    private static final int REQUEST_NOTIFICATIONS = 2002;
    private static final int REQUEST_SITE_SETTINGS = 2003;
    private static final int REQUEST_VOICE_SEARCH = 7002;
    private static final int REQUEST_VOICE_PERMISSION = 2012;
    private static final int REQUEST_EXTRAS = 2008;
    private static final int REQUEST_DEV_TOOLS = 2009;
    private static final int REQUEST_APP_UNLOCK = 2010;
    private static final int REQUEST_PRIVATE_UNLOCK = 2011;

    private static final int REQUEST_FILE_CHOOSER = 2004;
    private static final int REQUEST_PERMISSION_CAMERA = 2005;
    private static final int REQUEST_PERMISSION_MICROPHONE = 2006;
    private static final int REQUEST_PERMISSION_LOCATION = 2007;
    private String defaultUserAgent;
    private ValueCallback<Uri[]> fileChooserCallback;
    private SpeechRecognizer speechRecognizer;
    private int voiceSession;
    private boolean voiceSearchPendingPermission;
    private long voiceLevelSentAt;
    private PermissionRequest pendingPermissionRequest;
    private String pendingPermissionHost;
    private String pendingPermissionKey;
    private GeolocationPermissions.Callback pendingGeoCallback;
    private String pendingGeoOrigin;
    private boolean pendingGeoRetain;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private boolean pageFullscreen;
    private final Map<Integer, List<String>> privateTabHosts = new HashMap<Integer, List<String>>();
    private String pendingHttpAuthHost;
    private String pendingHttpAuthRealm;
    private HttpAuthHandler pendingHttpAuthHandler;
    private ClientCertRequest pendingClientCertRequest;
    private final Map<Integer, PendingPopup> pendingPopups =
            new HashMap<Integer, PendingPopup>();
    private final Set<Integer> popupPromptShown = new HashSet<Integer>();
    private final Map<Integer, Dialog> popupDialogs = new HashMap<Integer, Dialog>();

    private static final class PendingPopup {
        final String sourceUrl;
        final boolean privateSource;
        String url;
        String title = "";
        boolean finished;

        PendingPopup(String sourceUrl, boolean privateSource) {
            this.sourceUrl = TextUtils.isEmpty(sourceUrl) ? "about:blank" : sourceUrl;
            this.privateSource = privateSource;
            this.url = "about:blank";
        }
    }

    private final Map<Integer, Boolean> appliedMuteState = new HashMap<Integer, Boolean>();
    private ListPopupWindow suggestionPopup;
    private BaseAdapter suggestionAdapter;
    private final List<SuggestionItem> suggestionItems =
            new ArrayList<SuggestionItem>();
    private final Handler suggestionHandler = new Handler(Looper.getMainLooper());
    private Runnable suggestionFetch;
    private int suggestionGeneration;
    private int suggestionPosition = -1;
    private boolean updatingUrlBar;

    private static final int SUGGESTION_LIMIT = 8;

    private static final class SuggestionItem {
        final String title;
        final String subtitle;
        final String url;
        final int iconRes;

        SuggestionItem(String title, String subtitle, String url, int iconRes) {
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.url = url == null ? "" : url;
            this.iconRes = iconRes;
        }
    }

    private static final class SuggestionViewHolder {
        ImageView icon;
        TextView title;
        TextView subtitle;
    }
    private BroadcastReceiver mediaReceiver;
    private BroadcastReceiver bookmarksReceiver;
    private boolean activityResumed;
    private boolean appUnlocked;
    private boolean privateUnlocked;
    private boolean privatePromptShowing;
    private Runnable pendingPrivateAction;
    private ReadAloudController readAloud;
    private float readAloudRate = 1f;
    private String previousPageUrl = "";
    private int nightDimStrength;
    private float gestureStartX;
    private float gestureStartY;
    private boolean gestureTracking;
    private WebView gestureView;
    private int gestureSerial;

    private final TabManager.Listener tabsListener = new TabManager.Listener() {
        @Override
        public void onTabsChanged() {
            syncActiveTab();
            applyMuteStates();
            if (!activityResumed) {
                BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
                if (active != null && active.audible) {
                    showMediaNotification(active);
                } else {
                    cancelMediaNotification();
                }
            }
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        WebView.setWebContentsDebuggingEnabled(AdvancedStore.isDeveloperEnabled(this)
                && AdvancedStore.isRemoteDebugging(this));
        readAloud = new ReadAloudController(this);
        AdBlocker.initialize(this);
        adBlockEnabledOnResume = AdBlocker.isEnabled(this);
        adBlockCosmeticOnResume = AdBlocker.isCosmeticEnabled(this);
        adBlockEngineVersionOnResume = AdBlocker.engineVersion();
        settingsPrefs = getSharedPreferences(NotificationHelper.PREFS, MODE_PRIVATE);
        nightDimStrength = settingsPrefs.getInt("extra_night_dim", 0);

        webContainer = findViewById(R.id.webContainer);
        progressBar = findViewById(R.id.progress);
        toolbarContainer = findViewById(R.id.toolbarContainer);
        toolbarBar = findViewById(R.id.toolbar);
        InnerPageStyler.excludeSubtree(toolbarContainer);
        toolbarHeight = Math.round(44 * getResources().getDisplayMetrics().density);
        urlBarContainer = findViewById(R.id.urlBarContainer);
        urlBar = findViewById(R.id.urlBar);
        urlCopyButton = findViewById(R.id.urlCopyButton);
        urlClearButton = findViewById(R.id.urlClearButton);
        if (urlBarContainer instanceof ViewGroup) {
            ((ViewGroup) urlBarContainer).setAddStatesFromChildren(true);
        }
        urlBarContainer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (suggestionPopup != null && suggestionPopup.isShowing()
                        && right - left > 0 && right - left != oldRight - oldLeft) {
                    suggestionPopup.setWidth(right - left);
                    suggestionPopup.show();
                }
            }
        });
        menuButton = findViewById(R.id.menuButton);
        toolbarToggle = findViewById(R.id.toolbarToggle);
        tabsButton = findViewById(R.id.tabsButton);
        mediaButton = findViewById(R.id.mediaButton);
        siteLogo = findViewById(R.id.siteLogo);
        faviconLoader = new FaviconLoader();

        tabManager = TabManager.get(this);
        tabManager.addListener(tabsListener);

        CookieManager.getInstance().setAcceptCookie(true);

        menuButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showMenu(view);
            }
        });
        tabsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openTabsPage();
            }
        });
        mediaButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openVideoSources();
            }
        });
        setupFindBar();
        InnerPageStyler.excludeSubtree(findBar);
        applyToolbarPlacement();
        applyToolbarStyle();
        siteLogo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showSiteMenu(view);
            }
        });
        toolbarToggle.setListener(new FloatingToolbarToggle.Listener() {
            @Override
            public void onToggle() {
                toggleToolbar();
            }

            @Override
            public void onPositionChanged() {
                saveTogglePosition();
            }
        });
        applyToolbarToggleSettings();
        findViewById(R.id.root).addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right - left != oldRight - oldLeft
                        || bottom - top != oldBottom - oldTop) {
                    toolbarToggle.reclamp();
                }
            }
        });
        urlBar.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (!updatingUrlBar) {
                    updateUrlActionState();
                    showSuggestions(text == null ? "" : text.toString());
                }
            }

            @Override
            public void afterTextChanged(Editable editable) {
            }
        });
        urlBar.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                setUrlBarSearchMode(hasFocus && toolbarAvailable && !toolbarCollapsed);
                if (hasFocus) {
                    updateUrlActionState();
                    showSuggestions(urlBar.getText() == null
                            ? "" : urlBar.getText().toString());
                } else {
                    hideSuggestions();
                }
            }
        });
        urlBar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (urlBarSearchMode
                        && (suggestionPopup == null || !suggestionPopup.isShowing())) {
                    updateUrlActionState();
                    showSuggestions(urlBar.getText() == null
                            ? "" : urlBar.getText().toString());
                }
            }
        });
        urlCopyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String text = urlBar.getText() == null ? ""
                        : urlBar.getText().toString().trim();
                if (text.isEmpty()) {
                    text = currentUrl;
                }
                if (!TextUtils.isEmpty(text)) {
                    copyText(text);
                }
            }
        });
        urlClearButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                updatingUrlBar = true;
                urlBar.setText("");
                updatingUrlBar = false;
                urlBar.setSelection(0);
                updateUrlActionState();
                showSuggestions("");
                urlBar.requestFocus();
                InputMethodManager input = (InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (input != null) {
                    input.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
        urlBar.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                boolean enter = event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN;
                if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                    navigateFromBar();
                    return true;
                }
                return false;
            }
        });
        urlBar.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View view, int keyCode, KeyEvent event) {
                if (event == null || event.getAction() != KeyEvent.ACTION_DOWN
                        || suggestionPopup == null || !suggestionPopup.isShowing()
                        || suggestionAdapter == null) {
                    return false;
                }
                int count = suggestionAdapter.getCount();
                if (count <= 0) {
                    return false;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    suggestionPosition = suggestionPosition < 0
                            ? 0 : Math.min(count - 1, suggestionPosition + 1);
                    selectSuggestion(suggestionPosition);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    suggestionPosition = suggestionPosition <= 0
                            ? count - 1 : suggestionPosition - 1;
                    selectSuggestion(suggestionPosition);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_ENTER
                        && suggestionPosition >= 0
                        && suggestionPosition < suggestionItems.size()) {
                    activateSuggestion(suggestionPosition);
                    return true;
                }
                return false;
            }
        });

        if (!handleShortcutIntent(getIntent())) {
            if (!openUrlFromIntent(getIntent())) {
                syncActiveTab();
            }
        }
        registerMediaReceiver();
        registerBookmarksReceiver();
        updateManager = UpdateManager.getInstance(this);
        updateListener = new UpdateManager.Listener() {
            @Override
            public void onUpdateStateChanged(String state) {
                refreshPortalUpdateState();
            }
        };
        updateManager.addListener(updateListener);
        updateManager.checkForUpdates(null);
        NotificationHelper.maybeNotifyUpdate(this);
        NotificationHelper.maybeShowTip(this);
        maybePromptAppLock();
    }

    private void registerMediaReceiver() {
        mediaReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                handleMediaAction(intent == null ? null : intent.getAction());
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_MEDIA_PLAY);
        filter.addAction(ACTION_MEDIA_PAUSE);
        filter.addAction(ACTION_MEDIA_STOP);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(mediaReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mediaReceiver, filter);
        }
    }

    private void refreshPortalUpdateState() {
        if (tabViews == null) {
            return;
        }
        for (WebView view : tabViews.values()) {
            if (view != null && isHomeUrl(view.getUrl())) {
                view.evaluateJavascript(
                        "window.KSPortalRefreshUpdate&&window.KSPortalRefreshUpdate();",
                        null);
            }
        }
    }

    private void registerBookmarksReceiver() {
        bookmarksReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (webView != null && isHomeUrl(webView.getUrl())) {
                    webView.evaluateJavascript(
                            "window.KSPortalRefreshBookmarks&&window.KSPortalRefreshBookmarks()",
                            null);
                }
            }
        };
        IntentFilter filter = new IntentFilter(BookmarkRepository.ACTION_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(bookmarksReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(bookmarksReceiver, filter);
        }
    }

    private void handleMediaAction(String action) {
        WebView view = webView;
        if (action == null || view == null) {
            return;
        }
        if (ACTION_MEDIA_PLAY.equals(action)) {
            view.evaluateJavascript("(function(){var m=document.querySelector("
                    + "'video,audio');if(m){m.play();}})();", null);
            return;
        }
        if (ACTION_MEDIA_PAUSE.equals(action)) {
            view.evaluateJavascript("(function(){var m=document.querySelector("
                    + "'video,audio');if(m){m.pause();}})();", null);
            return;
        }
        if (ACTION_MEDIA_STOP.equals(action)) {
            view.evaluateJavascript("(function(){var m=document.querySelector("
                    + "'video,audio');if(m){m.pause();try{m.currentTime=0;}catch(e){}}})();",
                    null);
            BrowserTab active = tabManager.getActiveTab();
            if (active != null) {
                tabManager.setAudible(active.id, false);
            }
            cancelMediaNotification();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        cancelMediaNotification();
        applyToolbarPlacement();
        applyToolbarStyle();
        applyToolbarToggleSettings();
        AdBlocker.maybeUpdate();
        boolean adBlockEnabled = AdBlocker.isEnabled(this);
        boolean adBlockCosmetic = AdBlocker.isCosmeticEnabled(this);
        long adBlockEngineVersion = AdBlocker.engineVersion();
        boolean adBlockChanged = adBlockEnabled != adBlockEnabledOnResume
                || adBlockCosmetic != adBlockCosmeticOnResume
                || adBlockEngineVersion != adBlockEngineVersionOnResume;
        adBlockEnabledOnResume = adBlockEnabled;
        adBlockCosmeticOnResume = adBlockCosmetic;
        adBlockEngineVersionOnResume = adBlockEngineVersion;
        for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
            WebView tabView = entry.getValue();
            tabView.onResume();
            applyWebSettings(tabView.getSettings());
            BrowserTab tab = tabManager == null ? null : tabManager.findTab(entry.getKey());
            if (tab != null) {
                applySiteSettings(tabView, tab.url);
            }
        }
        if (adBlockChanged && webView != null && !isHomeUrl(currentUrl)) {
            reloadActiveTabWithSiteSettings();
        }
        if (updateManager != null) {
            updateManager.ensureChecked(5L * 60L * 1000L, null);
        }
        if (webView != null && isHomeUrl(currentUrl)) {
            webView.evaluateJavascript(
                    "window.KSPortalRefreshBackground&&window.KSPortalRefreshBackground();"
                            + "window.KSPortalRefreshPopupStyle&&window.KSPortalRefreshPopupStyle();"
                            + "window.KSPortalRefreshPageStyle&&window.KSPortalRefreshPageStyle();"
                            + "window.KSPortalRefreshTabs&&window.KSPortalRefreshTabs();"
                            + "window.KSPortalRefreshBookmarks&&window.KSPortalRefreshBookmarks();"
                            + "window.KSPortalRefreshUpdate&&window.KSPortalRefreshUpdate();"
                            + "window.KSPortalRefreshHome&&window.KSPortalRefreshHome()",
                    null);
        }
        applyScreenSecurity();
        maybePromptPrivateLock();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || isFinishing() || isInPipMode()) {
            return;
        }
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        if (tab == null || !tab.audible) {
            return;
        }
        try {
            List<RemoteAction> actions = new ArrayList<RemoteAction>();
            actions.add(new RemoteAction(
                    Icon.createWithResource(this, R.drawable.ic_play),
                    getString(R.string.media_action_play),
                    getString(R.string.media_action_play),
                    mediaActionIntent(ACTION_MEDIA_PLAY, 21)));
            actions.add(new RemoteAction(
                    Icon.createWithResource(this, R.drawable.ic_pause),
                    getString(R.string.media_action_pause),
                    getString(R.string.media_action_pause),
                    mediaActionIntent(ACTION_MEDIA_PAUSE, 22)));
            actions.add(new RemoteAction(
                    Icon.createWithResource(this, R.drawable.ic_close),
                    getString(R.string.media_action_stop),
                    getString(R.string.media_action_stop),
                    mediaActionIntent(ACTION_MEDIA_STOP, 23)));
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .setActions(actions)
                    .build());
        } catch (IllegalStateException ignored) {
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPictureInPicture,
                                              Configuration configuration) {
        super.onPictureInPictureModeChanged(inPictureInPicture, configuration);
        if (toolbarContainer != null) {
            toolbarContainer.setVisibility(inPictureInPicture ? View.GONE : View.VISIBLE);
        }
        if (toolbarToggle != null) {
            toolbarToggle.setVisibility(inPictureInPicture ? View.GONE : View.VISIBLE);
        }
        if (mediaButton != null) {
            if (inPictureInPicture) {
                mediaButtonVisible = false;
                mediaButton.setVisibility(View.GONE);
            } else {
                updateMediaButton();
            }
        }
        if (!inPictureInPicture && webView != null) {
            webView.onResume();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        observeGesture(event);
        return super.dispatchTouchEvent(event);
    }

    private void observeGesture(MotionEvent event) {
        if (event == null || isInPipMode()) {
            return;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            gestureTracking = false;
            gestureView = webView;
            if (gestureView == null || event.getPointerCount() != 1
                    || pointInView(toolbarToggle, event.getRawX(), event.getRawY())
                    || pointInView(findBar, event.getRawX(), event.getRawY())
                    || pointInView(toolbarContainer, event.getRawX(), event.getRawY())) {
                return;
            }
            gestureStartX = event.getRawX();
            gestureStartY = event.getRawY();
            gestureTracking = true;
            if (setting("gesture_pull_refresh", false)) {
                beginPullRefreshCheck(gestureView);
            }
            return;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            gestureTracking = false;
            return;
        }
        if (action != MotionEvent.ACTION_UP || !gestureTracking || gestureView == null
                || event.getPointerCount() != 1) {
            return;
        }
        gestureTracking = false;
        WebView view = gestureView;
        gestureView = null;
        float dx = event.getRawX() - gestureStartX;
        float dy = event.getRawY() - gestureStartY;
        int threshold = dp(72);
        if (setting("gesture_edge_swipe", true) && Math.abs(dx) > threshold
                && Math.abs(dx) > Math.abs(dy) * 1.5f) {
            int edge = dp(28);
            int width = getResources().getDisplayMetrics().widthPixels;
            if (gestureStartX <= edge && dx > 0 && view.canGoBack()) {
                view.goBack();
                return;
            }
            if (gestureStartX >= width - edge && dx < 0 && view.canGoForward()) {
                view.goForward();
                return;
            }
        }
        if (setting("gesture_pull_refresh", false) && dy > dp(120)
                && Math.abs(dy) > Math.abs(dx) * 1.5f) {
            finishPullRefreshCheck(view, gestureSerial);
        }
    }

    private void beginPullRefreshCheck(final WebView view) {
        if (view == null) {
            return;
        }
        final int serial = ++gestureSerial;
        view.evaluateJavascript(
                "(function(){"
                        + "if(window.__ksPortalPullHandler){"
                        + "document.removeEventListener('scroll',"
                        + "window.__ksPortalPullHandler,true);"
                        + "window.__ksPortalPullHandler=null;}"
                        + "window.__ksPortalPullId=" + serial + ";"
                        + "window.__ksPortalPullTop=false;"
                        + "window.__ksPortalPullMoved=false;"
                        + "var y=window.scrollY||window.pageYOffset"
                        + "||document.documentElement.scrollTop"
                        + "||document.body.scrollTop||0;"
                        + "if(y<=1){window.__ksPortalPullTop=true;"
                        + "window.__ksPortalPullHandler=function(){"
                        + "window.__ksPortalPullMoved=true;"
                        + "document.removeEventListener('scroll',"
                        + "window.__ksPortalPullHandler,true);"
                        + "window.__ksPortalPullHandler=null;};"
                        + "document.addEventListener('scroll',"
                        + "window.__ksPortalPullHandler,true);}"
                        + "return y;})()",
                null);
    }

    private void finishPullRefreshCheck(final WebView view, final int serial) {
        view.evaluateJavascript(
                "(function(){"
                        + "var y=window.scrollY||window.pageYOffset"
                        + "||document.documentElement.scrollTop"
                        + "||document.body.scrollTop||0;"
                        + "var ok=window.__ksPortalPullId===" + serial
                        + "&&window.__ksPortalPullTop===true"
                        + "&&window.__ksPortalPullMoved!==true"
                        + "&&y<=1;"
                        + "if(window.__ksPortalPullHandler){"
                        + "document.removeEventListener('scroll',"
                        + "window.__ksPortalPullHandler,true);"
                        + "window.__ksPortalPullHandler=null;}"
                        + "return ok?1:0;})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (serial != gestureSerial) {
                            return;
                        }
                        String clean = value == null ? ""
                                : value.replace("\"", "").trim();
                        if ("1".equals(clean)) {
                            reloadPage(view);
                        }
                    }
                });
    }

    private boolean pointInView(View view, float rawX, float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return false;
        }
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return rawX >= location[0] && rawX <= location[0] + view.getWidth()
                && rawY >= location[1] && rawY <= location[1] + view.getHeight();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        if (speechRecognizer != null) {
            stopPortalSpeechRecognizer(true);
            notifyPortalVoiceState("cancelled");
        }
        saveTabHistories();
        boolean inPip = isInPipMode();
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        boolean keepAudio = !inPip && active != null
                && active.audible && setting("media_background_audio", true);
        if (!inPip) {
            for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
                captureTabPreview(entry.getKey().intValue(), entry.getValue());
            }
            for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
                if (keepAudio && entry.getKey().intValue() == active.id) {
                    continue;
                }
                entry.getValue().onPause();
            }
        }
        if (keepAudio) {
            showMediaNotification(active);
        } else {
            cancelMediaNotification();
        }
        AdBlocker.flushStatistics();
        StorageManager.get(this).flush();
        adBlockEngineVersionOnResume = AdBlocker.engineVersion();
        super.onPause();
    }

    private boolean isInPipMode() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && isInPictureInPictureMode();
    }

    private PendingIntent mediaActionIntent(String action, int requestCode) {
        Intent intent = new Intent(action).setPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(this, requestCode, intent, flags);
    }

    private void showMediaNotification(BrowserTab tab) {
        if (tab == null) {
            return;
        }
        NotificationManager manager = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(MEDIA_CHANNEL,
                    getString(R.string.media_notification_channel),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        String title = tab.title;
        if (TextUtils.isEmpty(title)) {
            title = SiteSettingsStore.hostOf(tab.url);
        }
        if (tabManager.isPrivate(tab.id) || TextUtils.isEmpty(title)) {
            title = getString(R.string.media_private_tab);
        }
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, MEDIA_CHANNEL)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_play)
                .setContentTitle(title)
                .setContentText(getString(R.string.media_notification_text))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(R.drawable.ic_play, getString(R.string.media_action_play),
                        mediaActionIntent(ACTION_MEDIA_PLAY, 11))
                .addAction(R.drawable.ic_pause, getString(R.string.media_action_pause),
                        mediaActionIntent(ACTION_MEDIA_PAUSE, 12))
                .addAction(R.drawable.ic_close, getString(R.string.media_action_stop),
                        mediaActionIntent(ACTION_MEDIA_STOP, 13));
        try {
            manager.notify(MEDIA_NOTIFICATION_ID, builder.build());
        } catch (SecurityException ignored) {
        }
    }

    private void cancelMediaNotification() {
        NotificationManager manager = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.cancel(MEDIA_NOTIFICATION_ID);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleShortcutIntent(intent)) {
            return;
        }
        openUrlFromIntent(intent);
    }

    private boolean openUrlFromIntent(Intent intent) {
        String url = urlFromIntent(intent);
        if (url == null) {
            return false;
        }
        toolbarCollapsed = false;
        hideKeyboard();
        urlBar.clearFocus();
        if (intent.getBooleanExtra(EXTRA_OPEN_PRIVATE, false)) {
            openUrlInPrivateTab(url, 0);
        } else if (intent.getBooleanExtra(EXTRA_OPEN_NEW_TAB, false)) {
            tabManager.addTab(url, 0);
            syncActiveTab();
        } else {
            openUrlInActiveTab(url);
        }
        return true;
    }

    private boolean handleShortcutIntent(Intent intent) {
        if (intent == null || Intent.ACTION_MAIN.equals(intent.getAction())) {
            return false;
        }
        String action = intent.getAction();
        if (ACTION_NEW_PRIVATE_TAB.equals(action)) {
            runWithPrivateUnlock(new Runnable() {
                @Override
                public void run() {
                    openUrlInPrivateTab(newTabUrl(), 0);
                }
            });
            return true;
        }
        if (ACTION_NEW_TAB.equals(action)) {
            tabManager.addTab(newTabUrl(), 0);
            syncActiveTab();
            return true;
        }
        if (ACTION_SEARCH.equals(action)) {
            focusSearchBar();
            return true;
        }
        if (ACTION_DOWNLOADS.equals(action)) {
            openDownloadsPage();
            return true;
        }
        return false;
    }

    private void focusSearchBar() {
        urlBar.post(new Runnable() {
            @Override
            public void run() {
                urlBar.requestFocus();
                urlBar.setSelection(urlBar.getText().length());
                InputMethodManager input = (InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (input != null) {
                    input.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private void openUrlInActiveTab(String url) {
        BrowserTab tab = tabManager.getActiveTab();
        if (tab == null) {
            tabManager.addTab(url, 0);
            return;
        }
        WebView view = tabViews.get(tab.id);
        if (view != null) {
            loadUrlWithSettings(view, url);
        } else {
            tabManager.updateTab(tab.id, url, null);
            syncActiveTab();
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createWebView(final BrowserTab tab) {
        WebView view = new WebView(this);
        view.setBackgroundColor(0xFF08090B);

        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        view.addJavascriptInterface(new PortalBridge(tab.id), "KSPortalNative");
        view.addJavascriptInterface(new WebContentBridge(tab.id), "KSPortalWeb");
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setGeolocationEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setUserAgentString(settings.getUserAgentString() + " KSPortal/"
                + AppInfo.versionName(this));
        if (defaultUserAgent == null) {
            defaultUserAgent = settings.getUserAgentString();
        }
        applyWebSettings(settings);
        applySiteSettings(view, tab.url);

        view.setWebViewClient(new WebViewClient() {
            private volatile String pageHost = SiteSettingsStore.hostOf(tab.url);
            private volatile String pageUrl = tab.url;

            @Override
            public boolean shouldOverrideUrlLoading(WebView current, WebResourceRequest request) {
                if (pendingPopups.containsKey(tab.id)) {
                    return false;
                }
                Uri uri = request.getUrl();
                boolean web = "http".equalsIgnoreCase(uri.getScheme())
                        || "https".equalsIgnoreCase(uri.getScheme());
                if (request.isForMainFrame()
                        && "GET".equalsIgnoreCase(request.getMethod())
                        && web
                        && !uri.toString().equals(current.getUrl())
                        && (requestHeaders() != null
                        || (setting("security_secure_connections", true)
                        && "http".equalsIgnoreCase(uri.getScheme())))) {
                    loadUrlWithSettings(current, uri.toString());
                    return true;
                }
                return openExternallyIfNeeded(uri);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView current, String url) {
                if (pendingPopups.containsKey(tab.id)) {
                    return false;
                }
                Uri uri = Uri.parse(url);
                boolean web = "http".equalsIgnoreCase(uri.getScheme())
                        || "https".equalsIgnoreCase(uri.getScheme());
                if (web && !url.equals(current.getUrl())
                        && (requestHeaders() != null
                        || (setting("security_secure_connections", true)
                        && "http".equalsIgnoreCase(uri.getScheme())))) {
                    loadUrlWithSettings(current, url);
                    return true;
                }
                return openExternallyIfNeeded(uri);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView current,
                                                              WebResourceRequest request) {
                if (request != null) {
                    String requestUrl = request.getUrl().toString();
                    if (!privateTabs.contains(tab.id)
                            && (!request.isForMainFrame()
                            || VideoSniffer.looksLikeMedia(requestUrl))) {
                        if (VideoSniffer.recordRequest(tab.id, requestUrl)) {
                            scheduleMediaButtonUpdate();
                        }
                    }
                    WebResourceResponse blocked = null;
                    if (!request.isForMainFrame()
                            && isAdBlockEnabledFor(pageUrl)) {
                        blocked = AdBlocker.intercept(MainActivity.this, pageUrl,
                                pageHost, request);
                    }
                    if (AdvancedStore.isDeveloperEnabled(MainActivity.this)
                            && AdvancedStore.isRequestLogEnabled(MainActivity.this)
                            && !privateTabs.contains(tab.id)) {
                        RequestLogStore.record(requestUrl, request.isForMainFrame(),
                                blocked != null);
                    }
                    if (blocked != null) {
                        return blocked;
                    }
                }
                return super.shouldInterceptRequest(current, request);
            }

            @Override
            public void onPageStarted(WebView current, String url, Bitmap favicon) {
                VideoSniffer.reset(tab.id, url);
                if (pendingPopups.containsKey(tab.id)) {
                    pageUrl = url;
                    pageHost = SiteSettingsStore.hostOf(url);
                    applySiteSettings(current, url);
                    handlePendingPopupLoad(current, tab, url);
                    return;
                }
                removeErrorOverlay(current);
                if (!TextUtils.isEmpty(pageUrl) && !pageUrl.equals(url)
                        && !isHomeUrl(pageUrl)) {
                    previousPageUrl = pageUrl;
                }
                pageUrl = url;
                pageHost = SiteSettingsStore.hostOf(url);
                if (launchLoaderPending && !isHomeUrl(url)) {
                    launchLoaderPending = false;
                }
                tab.loading = true;
                tab.progress = 0;
                applySiteSettings(current, url);
                tabManager.updateTab(tab.id, url, null);
                if (isActiveTab(tab)) {
                    closeFindBar();
                    progressBar.setProgress(0);
                    progressBar.setVisibility(View.VISIBLE);
                    updateChrome(url);
                }
            }

            @Override
            public void onPageCommitVisible(WebView current, String url) {
                if (pendingPopups.containsKey(tab.id)) {
                    return;
                }
                pageUrl = url;
                pageHost = SiteSettingsStore.hostOf(url);
                injectAdBlock(current, url);
            }

            @Override
            public void onPageFinished(WebView current, String url) {
                launchLoaderPending = false;
                if (pendingPopups.containsKey(tab.id)) {
                    PendingPopup pending = pendingPopups.get(tab.id);
                    if (pending != null) {
                        pending.url = TextUtils.isEmpty(url) ? pending.url : url;
                        pending.title = current.getTitle();
                        pending.finished = true;
                    }
                    pageUrl = url;
                    pageHost = SiteSettingsStore.hostOf(url);
                    tab.loading = false;
                    tab.progress = 100;
                    return;
                }
                pageUrl = url;
                pageHost = SiteSettingsStore.hostOf(url);
                rememberPrivateHost(tab.id, url);
                tab.loading = false;
                tab.progress = 100;
                applyScreenWidth(current, url);
                String title = current.getTitle();
                tabManager.updateTab(tab.id, url, cleanRecentName(title, url));
                if (!privateTabs.contains(tab.id)) {
                    SiteSettingsStore.recordVisit(MainActivity.this,
                            SiteSettingsStore.hostOf(url));
                    recordRecent(url, title);
                    recordHistory(url, title);
                }
                if (!privateTabs.contains(tab.id)) {
                    injectWebAssist(current, url);
                }
                injectAdBlock(current, url);
                if (!privateTabs.contains(tab.id)) {
                    applyAdvancedPageFeatures(current, url);
                }
                injectAudioWatcher(current, tab);
                if (!privateTabs.contains(tab.id)) {
                    VideoSniffer.setPage(tab.id, url, title);
                    injectMediaWatcher(current);
                    scanPageMedia(current, tab.id, url, title);
                    final int scanTabId = tab.id;
                    final String scanUrl = url;
                    final String scanTitle = title;
                    current.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (tabManager.findTab(scanTabId) != null
                                    && !privateTabs.contains(scanTabId)) {
                                WebView scanView = tabViews.get(scanTabId);
                                if (scanView != null && scanUrl.equals(scanView.getUrl())) {
                                    scanPageMedia(scanView, scanTabId, scanUrl, scanTitle);
                                }
                            }
                        }
                    }, 2500);
                    detectPasskeySupport(current, url);
                }
                if (isActiveTab(tab)) {
                    progressBar.setVisibility(View.GONE);
                    updateChrome(url);
                }
                scheduleTabPreview(tab.id, current);
                restoreCacheMode(current);
                if (isHomeUrl(url)) {
                    current.evaluateJavascript(
                            "window.KSPortalRefreshBackground&&window.KSPortalRefreshBackground();"
                                    + "window.KSPortalRefreshPopupStyle&&window.KSPortalRefreshPopupStyle();"
                                    + "window.KSPortalRefreshPageStyle&&window.KSPortalRefreshPageStyle();"
                                    + "window.KSPortalRefreshTabs&&window.KSPortalRefreshTabs();"
                                    + "window.KSPortalRefreshBookmarks&&window.KSPortalRefreshBookmarks();"
                                    + "window.KSPortalRefreshUpdate&&window.KSPortalRefreshUpdate();"
                                    + "window.KSPortalRefreshHome&&window.KSPortalRefreshHome()",
                            null);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView current, String url, boolean isReload) {
                if (pendingPopups.containsKey(tab.id)) {
                    PendingPopup pending = pendingPopups.get(tab.id);
                    if (pending != null && !TextUtils.isEmpty(url)) {
                        pending.url = url;
                    }
                    return;
                }
                tabManager.updateTab(tab.id, url, null);
                rememberPrivateHost(tab.id, url);
                if (isActiveTab(tab)) {
                    updateChrome(url);
                }
            }

            @Override
            public void onReceivedError(WebView current, WebResourceRequest request,
                                        WebResourceError error) {
                if (pendingPopups.containsKey(tab.id)) {
                    return;
                }
                if (request.isForMainFrame()) {
                    fallbackToInsecure(current, request.getUrl().toString());
                }
            }

            @Override
            public void onReceivedError(WebView current, int errorCode, String description,
                                        String failingUrl) {
                if (pendingPopups.containsKey(tab.id)) {
                    return;
                }
                fallbackToInsecure(current, failingUrl);
            }

            @Override
            public void onReceivedHttpError(WebView current, WebResourceRequest request,
                                            WebResourceResponse errorResponse) {
                if (pendingPopups.containsKey(tab.id)) {
                    return;
                }
                if (request == null || !request.isForMainFrame()
                        || errorResponse == null) {
                    return;
                }
                int status = errorResponse.getStatusCode();
                if (status >= 400) {
                    showLoadError(current, request.getUrl().toString(),
                            getString(R.string.error_page_http, status));
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView current,
                                               RenderProcessGoneDetail detail) {
                int tabId = -1;
                for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
                    if (entry.getValue() == current) {
                        tabId = entry.getKey();
                        break;
                    }
                }
                if (tabId < 0) {
                    return false;
                }
                removeErrorOverlay(current);
                tabViews.remove(tabId);
                if (webContainer != null) {
                    webContainer.removeView(current);
                }
                current.removeJavascriptInterface("KSPortalNative");
                current.removeJavascriptInterface("KSPortalWeb");
                current.destroy();
                BrowserTab tab = tabManager.findTab(tabId);
                if (tab != null) {
                    tab.loading = false;
                    tab.progress = 0;
                }
                if (tabManager.getActiveTabId() == tabId) {
                    syncActiveTab();
                }
                KsToast.show(MainActivity.this, R.string.renderer_crashed);
                return true;
            }

            @Override
            public void onReceivedSslError(final WebView current,
                                           final SslErrorHandler handler,
                                           SslError error) {
                if (handler == null || error == null) {
                    return;
                }
                if (pendingPopups.containsKey(tab.id)) {
                    handler.cancel();
                    return;
                }
                String host = error.getUrl();
                String pageHost = SiteSettingsStore.hostOf(current.getUrl());
                if (!pageHost.isEmpty()
                        && !pageHost.equals(SiteSettingsStore.hostOf(host))) {
                    handler.cancel();
                    return;
                }
                SslCertificate certificate = error.getCertificate();
                String issuedTo = certificate == null ? ""
                        : certificateName(certificate.getIssuedTo());
                String issuedBy = certificate == null ? ""
                        : certificateName(certificate.getIssuedBy());
                String message = getString(R.string.ssl_warning_message,
                        host, sslErrorText(error.getPrimaryError()),
                        issuedTo, issuedBy);
                final String insecure = insecureVersionOf(host);
                final WebView failedView = current;
                KsDialog.confirm(MainActivity.this, R.string.ssl_warning_title, message,
                        R.string.ssl_go_back, R.string.ssl_continue, true,
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                handler.cancel();
                                if (insecure != null) {
                                    String site = SiteSettingsStore.hostOf(host);
                                    SiteSettingsStore.setBoolean(MainActivity.this, site,
                                            SiteSettingsStore.KEY_HTTPS_EXCEPTION, true);
                                    removeErrorOverlay(failedView);
                                    failedView.loadUrl(insecure);
                                }
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                handler.cancel();
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                handler.cancel();
                            }
                        });
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView current,
                                                  final HttpAuthHandler handler,
                                                  String host, String realm) {
                if (handler == null) {
                    return;
                }
                if (pendingPopups.containsKey(tab.id)) {
                    handler.cancel();
                    return;
                }
                KsDialog.credentials(MainActivity.this,
                        TextUtils.isEmpty(realm)
                                ? getString(R.string.http_auth_title, host)
                                : getString(R.string.http_auth_title_realm, host, realm),
                        R.string.dialog_cancel, R.string.http_auth_action,
                        R.string.http_auth_username, R.string.http_auth_password,
                        new KsDialog.CredentialAction() {
                            @Override
                            public void run(String username, String password) {
                                DownloadRepository.setAuth(host, username, password);
                                handler.proceed(username, password);
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                handler.cancel();
                            }
                        });
            }

            @Override
            public void onReceivedClientCertRequest(WebView current,
                                                    final ClientCertRequest request) {
                if (request == null) {
                    return;
                }
                pendingClientCertRequest = request;
                KeyChain.choosePrivateKeyAlias(MainActivity.this,
                        new KeyChainAliasCallback() {
                            @Override
                            public void alias(final String alias) {
                                if (TextUtils.isEmpty(alias)) {
                                    request.cancel();
                                    pendingClientCertRequest = null;
                                    return;
                                }
                                new Thread(new Runnable() {
                                    @Override
                                    public void run() {
                                        try {
                                            PrivateKey key = KeyChain.getPrivateKey(
                                                    getApplicationContext(), alias);
                                            X509Certificate[] chain = KeyChain.getCertificateChain(
                                                    getApplicationContext(), alias);
                                            if (key == null || chain == null) {
                                                request.cancel();
                                            } else {
                                                request.proceed(key, chain);
                                            }
                                        } catch (Exception exception) {
                                            request.cancel();
                                        } finally {
                                            pendingClientCertRequest = null;
                                        }
                                    }
                                }).start();
                            }
                        },
                        request.getKeyTypes(), request.getPrincipals(),
                        request.getHost(), request.getPort(), null);
            }
        });

        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView current, String url, String message,
                                     final JsResult result) {
                String host = SiteSettingsStore.hostOf(url);
                KsDialog.confirm(MainActivity.this, R.string.js_alert_title,
                        TextUtils.isEmpty(host) ? message
                                : host + "\n\n" + message,
                        0, R.string.dialog_ok, false,
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.confirm();
                            }
                        }, null, new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.cancel();
                            }
                        });
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView current, String url, String message,
                                       final JsResult result) {
                String host = SiteSettingsStore.hostOf(url);
                KsDialog.confirm(MainActivity.this, R.string.js_confirm_title,
                        TextUtils.isEmpty(host) ? message
                                : host + "\n\n" + message,
                        R.string.dialog_cancel, R.string.dialog_ok, false,
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.confirm();
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.cancel();
                            }
                        }, new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.cancel();
                            }
                        });
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView current, String url, String message,
                                      String defaultValue, final JsPromptResult result) {
                if (LOGIN_PROMPT_PREFIX.equals(message)) {
                    result.confirm("");
                    handleLoginPrompt(tab.id, url, defaultValue);
                    return true;
                }
                String host = SiteSettingsStore.hostOf(url);
                CharSequence title = TextUtils.isEmpty(host)
                        ? getString(R.string.js_prompt_title)
                        : getString(R.string.js_prompt_title_host, host, message);
                KsDialog.input(MainActivity.this, title,
                        defaultValue == null ? "" : defaultValue,
                        R.string.js_prompt_hint, R.string.dialog_ok,
                        InputType.TYPE_CLASS_TEXT, new KsDialog.TextAction() {
                            @Override
                            public boolean onSubmit(String value) {
                                result.confirm(value);
                                return true;
                            }
                        }, new KsDialog.Action() {
                            @Override
                            public void run() {
                                result.cancel();
                            }
                        });
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                if (AdvancedStore.isDeveloperEnabled(MainActivity.this)
                        && message != null) {
                    String source = message.sourceId();
                    if (!TextUtils.isEmpty(source)) {
                        source = "  " + source + ":" + message.lineNumber();
                    } else {
                        source = "";
                    }
                    ConsoleLogStore.add(message.messageLevel() == null ? "LOG"
                            : message.messageLevel().name(), message.message() + source);
                }
                return true;
            }

            @Override
            public void onProgressChanged(WebView current, int newProgress) {
                tab.progress = newProgress;
                if (newProgress >= 100) {
                    tab.loading = false;
                }
                if (!isActiveTab(tab)) {
                    return;
                }
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView current, String title) {
                if (!TextUtils.isEmpty(title)) {
                    tabManager.updateTab(tab.id, null, cleanRecentName(title, current.getUrl()));
                }
                if (!privateTabs.contains(tab.id)) {
                    recordRecent(current.getUrl(), title);
                }
            }

            @Override
            public void onReceivedIcon(WebView current, Bitmap icon) {
                tabManager.updateFavicon(tab.id, hostOf(current.getUrl()), icon);
            }

            @Override
            public boolean onShowFileChooser(WebView current,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileChooserCallback != null) {
                    fileChooserCallback.onReceiveValue(null);
                }
                fileChooserCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                boolean multiple = params != null
                        && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                String[] accept = params == null ? null : params.getAcceptTypes();
                if (accept != null && accept.length > 0 && !TextUtils.isEmpty(accept[0])) {
                    if (accept.length == 1) {
                        intent.setType(accept[0]);
                    } else {
                        intent.putExtra(Intent.EXTRA_MIME_TYPES, accept);
                    }
                }
                try {
                    startActivityForResult(Intent.createChooser(intent,
                            getString(R.string.file_chooser_title)), REQUEST_FILE_CHOOSER);
                } catch (ActivityNotFoundException exception) {
                    fileChooserCallback = null;
                    KsToast.show(MainActivity.this, R.string.no_app_found);
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                if (request == null || request.getOrigin() == null) {
                    return;
                }
                String origin = request.getOrigin().toString();
                String host = SiteSettingsStore.hostOf(origin);
                boolean wantsCamera = false;
                boolean wantsMicrophone = false;
                String[] resources = request.getResources();
                for (int i = 0; i < resources.length; i++) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resources[i])) {
                        wantsCamera = true;
                    }
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resources[i])) {
                        wantsMicrophone = true;
                    }
                }
                if (!wantsCamera && !wantsMicrophone) {
                    for (int i = 0; i < resources.length; i++) {
                        if (!PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                                .equals(resources[i])) {
                            request.deny();
                            return;
                        }
                    }
                    request.grant(resources);
                    return;
                }
                for (int i = 0; i < resources.length; i++) {
                    if (!PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resources[i])
                            && !PermissionRequest.RESOURCE_AUDIO_CAPTURE
                            .equals(resources[i])) {
                        request.deny();
                        return;
                    }
                }
                String key = wantsCamera && wantsMicrophone
                        ? "camera_microphone" : wantsCamera ? "camera" : "microphone";
                String cameraValue = SiteSettingsStore.getPermission(MainActivity.this,
                        host, "camera", SiteSettingsStore.PERMISSION_ASK);
                String microphoneValue = SiteSettingsStore.getPermission(MainActivity.this,
                        host, "microphone", SiteSettingsStore.PERMISSION_ASK);
                boolean blocked = (wantsCamera
                        && SiteSettingsStore.PERMISSION_BLOCKED.equals(cameraValue))
                        || (wantsMicrophone
                        && SiteSettingsStore.PERMISSION_BLOCKED.equals(microphoneValue));
                if (blocked) {
                    request.deny();
                    return;
                }
                boolean allowed = (!wantsCamera
                        || SiteSettingsStore.PERMISSION_ALLOWED.equals(cameraValue))
                        && (!wantsMicrophone
                        || SiteSettingsStore.PERMISSION_ALLOWED.equals(microphoneValue));
                if (allowed) {
                    grantPermissionRequest(request, permissionList(wantsCamera, wantsMicrophone));
                    return;
                }
                pendingPermissionRequest = request;
                pendingPermissionHost = host;
                pendingPermissionKey = key;
                final String requestKey = key;
                int title = wantsCamera && wantsMicrophone
                        ? R.string.permission_camera_microphone_title
                        : wantsCamera ? R.string.permission_camera_title
                        : R.string.permission_microphone_title;
                KsDialog.confirm(MainActivity.this, title,
                        getString(R.string.permission_site_message,
                                host.isEmpty() ? origin : host),
                        R.string.permission_block, R.string.permission_allow, false,
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                if (requestKey.contains("camera")) {
                                    SiteSettingsStore.setPermission(MainActivity.this,
                                            pendingPermissionHost, "camera",
                                            SiteSettingsStore.PERMISSION_ALLOWED);
                                }
                                if (requestKey.contains("microphone")) {
                                    SiteSettingsStore.setPermission(MainActivity.this,
                                            pendingPermissionHost, "microphone",
                                            SiteSettingsStore.PERMISSION_ALLOWED);
                                }
                                grantPermissionRequest(pendingPermissionRequest,
                                        permissionList(requestKey.contains("camera"),
                                                requestKey.contains("microphone")));
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                if (requestKey.contains("camera")) {
                                    SiteSettingsStore.setPermission(MainActivity.this,
                                            pendingPermissionHost, "camera",
                                            SiteSettingsStore.PERMISSION_BLOCKED);
                                }
                                if (requestKey.contains("microphone")) {
                                    SiteSettingsStore.setPermission(MainActivity.this,
                                            pendingPermissionHost, "microphone",
                                            SiteSettingsStore.PERMISSION_BLOCKED);
                                }
                                if (pendingPermissionRequest != null) {
                                    pendingPermissionRequest.deny();
                                }
                                clearPendingPermission();
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                if (pendingPermissionRequest != null) {
                                    pendingPermissionRequest.deny();
                                }
                                clearPendingPermission();
                            }
                        });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(final String origin,
                                                           final GeolocationPermissions.Callback callback) {
                String host = SiteSettingsStore.hostOf(origin);
                String stored = SiteSettingsStore.getPermission(MainActivity.this, host,
                        "location", SiteSettingsStore.PERMISSION_ASK);
                if (SiteSettingsStore.PERMISSION_BLOCKED.equals(stored)) {
                    callback.invoke(origin, false, false);
                    return;
                }
                pendingGeoCallback = callback;
                pendingGeoOrigin = origin;
                pendingGeoRetain = true;
                if (SiteSettingsStore.PERMISSION_ALLOWED.equals(stored)) {
                    grantGeolocation(origin);
                    return;
                }
                KsDialog.confirm(MainActivity.this, R.string.permission_location_title,
                        getString(R.string.permission_site_message,
                                host.isEmpty() ? origin : host),
                        R.string.permission_block, R.string.permission_allow, false,
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                SiteSettingsStore.setPermission(MainActivity.this,
                                        host, "location",
                                        SiteSettingsStore.PERMISSION_ALLOWED);
                                grantGeolocation(origin);
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                SiteSettingsStore.setPermission(MainActivity.this,
                                        host, "location",
                                        SiteSettingsStore.PERMISSION_BLOCKED);
                                finishGeolocation(false);
                            }
                        },
                        new KsDialog.Action() {
                            @Override
                            public void run() {
                                finishGeolocation(false);
                            }
                        });
            }

            @Override
            public void onShowCustomView(View view,
                                         WebChromeClient.CustomViewCallback callback) {
                if (fullscreenView != null) {
                    if (callback != null) {
                        callback.onCustomViewHidden();
                    }
                    return;
                }
                closeFindBar();
                fullscreenView = view;
                fullscreenCallback = callback;
                pageFullscreen = true;
                ViewGroup root = findViewById(R.id.root);
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                if (webContainer != null) {
                    webContainer.setVisibility(View.GONE);
                }
                toolbarContainer.setVisibility(View.GONE);
                toolbarToggle.setVisibility(View.GONE);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                applyImmersive(true);
                updateMediaButton();
                if (mediaButton != null && mediaButtonVisible) {
                    mediaButton.bringToFront();
                }
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }

            @Override
            public boolean onCreateWindow(WebView current, boolean isDialog,
                                          boolean isUserGesture,
                                          android.os.Message resultMsg) {
                if (!isUserGesture) {
                    return false;
                }
                String pageUrl = current.getUrl();
                String host = SiteSettingsStore.hostOf(pageUrl);
                if (AdBlocker.pagePolicy(MainActivity.this,
                        pageUrl).popupBlockSuggested) {
                    KsToast.show(MainActivity.this, R.string.popup_blocked);
                    return false;
                }
                boolean allow = SiteSettingsStore.getBoolean(MainActivity.this, host,
                        SiteSettingsStore.KEY_POPUPS, false);
                if (!allow && !pendingPopups.isEmpty()) {
                    KsToast.show(MainActivity.this, R.string.popup_blocked);
                    return false;
                }
                int sourceTabId = -1;
                for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
                    if (entry.getValue() == current) {
                        sourceTabId = entry.getKey().intValue();
                        break;
                    }
                }
                BrowserTab created = allow
                        ? tabManager.addTab("about:blank", 0)
                        : tabManager.addTabInBackground("about:blank", 0);
                if (!allow) {
                    pendingPopups.put(created.id, new PendingPopup(pageUrl,
                            sourceTabId >= 0 && privateTabs.contains(sourceTabId)));
                }
                WebView target = tabViews.get(created.id);
                if (target == null) {
                    target = createWebView(created);
                    tabViews.put(created.id, target);
                    webContainer.addView(target, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    target.setVisibility(View.GONE);
                }
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(target);
                resultMsg.sendToTarget();
                if (allow) {
                    syncActiveTab();
                } else {
                    schedulePopupPrompt(created.id, target);
                }
                return true;
            }
        });

        view.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                if (TextUtils.isEmpty(url) || pendingPopups.containsKey(tab.id)) {
                    return;
                }
                BrowserTab active = tabManager.getActiveTab();
                if (active != null && privateTabs.contains(active.id)) {
                    KsToast.show(MainActivity.this, R.string.private_action_blocked);
                    return;
                }
                if (url.startsWith("data:")) {
                    saveDataUrl(url, null, mimeType);
                    return;
                }
                if (url.startsWith("blob:")) {
                    fetchBlobDownload(view, url, contentDisposition, mimeType);
                    return;
                }
                requestDownload(url, userAgent, contentDisposition, mimeType, contentLength);
            }
        });

        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View touched, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    collapseToolbar();
                }
                return false;
            }
        });
        view.setLongClickable(true);
        view.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View touched) {
                WebView.HitTestResult hit = view.getHitTestResult();
                if (hit == null) {
                    return false;
                }
                final String extra = hit.getExtra();
                if (TextUtils.isEmpty(extra)) {
                    return false;
                }
                int type = hit.getType();
                if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                    showLinkContextMenu(view, extra, false);
                    return true;
                }
                if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    showLinkContextMenu(view, extra, false);
                    return true;
                }
                if (type == WebView.HitTestResult.IMAGE_TYPE) {
                    showImageContextMenu(view, extra);
                    return true;
                }
                return false;
            }
        });
        return view;
    }

    private void schedulePopupPrompt(final int tabId, final WebView target) {
        target.postDelayed(new Runnable() {
            @Override
            public void run() {
                PendingPopup pending = pendingPopups.get(tabId);
                if (pending == null || popupPromptShown.contains(tabId)) {
                    return;
                }
                String url = target.getUrl();
                if (!TextUtils.isEmpty(url)) {
                    pending.url = url;
                }
                if (popupPromptShown.add(tabId)) {
                    showPopupPrompt(tabId, pending);
                }
            }
        }, 700);
    }

    private void handlePendingPopupLoad(final WebView view, final BrowserTab tab, String url) {
        final PendingPopup pending = pendingPopups.get(tab.id);
        if (pending == null) {
            return;
        }
        String resolved = TextUtils.isEmpty(url) ? "about:blank" : url;
        pending.url = resolved;
        if (!popupPromptShown.add(tab.id)) {
            return;
        }
        view.post(new Runnable() {
            @Override
            public void run() {
                PendingPopup live = pendingPopups.get(tab.id);
                if (live == null) {
                    popupPromptShown.remove(tab.id);
                    return;
                }
                showPopupPrompt(tab.id, live);
            }
        });
    }

    private void showPopupPrompt(final int tabId, PendingPopup pending) {
        if (isFinishing() || isDestroyed()) {
            discardPendingPopup(tabId);
            return;
        }
        String popupUrl = "about:blank".equals(pending.url)
                ? getString(R.string.popup_confirm_blank_url) : pending.url;
        hideKeyboard();
        urlBar.clearFocus();
        Dialog dialog = PopupConfirmDialog.show(this, pending.sourceUrl, popupUrl,
                new PopupConfirmDialog.Listener() {
                    @Override
                    public void onOpen() {
                        openPendingPopup(tabId);
                    }

                    @Override
                    public void onBlock() {
                        discardPendingPopup(tabId);
                    }
                });
        if (dialog != null) {
            popupDialogs.put(tabId, dialog);
        } else {
            discardPendingPopup(tabId);
        }
    }

    private void openPendingPopup(int tabId) {
        PendingPopup pending = pendingPopups.remove(tabId);
        popupPromptShown.remove(tabId);
        popupDialogs.remove(tabId);
        BrowserTab tab = tabManager.findTab(tabId);
        WebView view = tabViews.get(tabId);
        if (tab == null || view == null) {
            return;
        }
        if (pending != null && pending.privateSource) {
            privateTabs.add(tabId);
            tabManager.setPrivate(tabId, true);
            if (privateTabHosts.get(tabId) == null) {
                privateTabHosts.put(tabId, new ArrayList<String>());
            }
        }
        String url = pending == null ? "about:blank" : pending.url;
        if (!"about:blank".equals(url)) {
            applySiteSettings(view, url);
            tab.url = url;
        }
        tabManager.selectTab(tabId);
        if (pending != null && pending.finished) {
            finalizePendingPopup(tabId, pending.title);
        }
    }

    private void finalizePendingPopup(int tabId, String title) {
        BrowserTab tab = tabManager.findTab(tabId);
        WebView view = tabViews.get(tabId);
        if (tab == null || view == null) {
            return;
        }
        String url = view.getUrl();
        if (TextUtils.isEmpty(url) || isHomeUrl(url)) {
            return;
        }
        tab.loading = false;
        tab.progress = 100;
        applyScreenWidth(view, url);
        String pageTitle = TextUtils.isEmpty(title) ? view.getTitle() : title;
        tabManager.updateTab(tabId, url, cleanRecentName(pageTitle, url));
        if (!privateTabs.contains(tabId)) {
            recordRecent(url, pageTitle);
            recordHistory(url, pageTitle);
            injectWebAssist(view, url);
        }
        injectAdBlock(view, url);
        injectAudioWatcher(view, tab);
        updateChrome(url);
        scheduleTabPreview(tabId, view);
    }

    private void discardPendingPopup(int tabId) {
        pendingPopups.remove(tabId);
        popupPromptShown.remove(tabId);
        Dialog dialog = popupDialogs.remove(tabId);
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
        if (tabManager.findTab(tabId) != null) {
            tabManager.closeTab(tabId);
        }
    }

    private boolean isActiveTab(BrowserTab tab) {
        return tab != null && tabManager.getActiveTabId() == tab.id;
    }

    private void saveTabHistories() {
        SharedPreferences.Editor editor = getSharedPreferences(
                "ks_tab_history", MODE_PRIVATE).edit();
        for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
            int tabId = entry.getKey().intValue();
            if (tabManager != null && tabManager.isPrivate(tabId)) {
                editor.remove("h" + tabId);
                continue;
            }
            saveTabHistory(editor, tabId, entry.getValue());
        }
        editor.apply();
    }

    private void saveTabHistory(SharedPreferences.Editor editor, int tabId, WebView view) {
        try {
            Bundle state = new Bundle();
            if (view.saveState(state) == null) {
                return;
            }
            Parcel parcel = Parcel.obtain();
            try {
                parcel.writeBundle(state);
                editor.putString("h" + tabId, Base64.encodeToString(
                        parcel.marshall(), Base64.NO_WRAP));
            } finally {
                parcel.recycle();
            }
        } catch (RuntimeException ignored) {
        }
    }

    private boolean restoreTabHistory(WebView view, BrowserTab tab) {
        if (tab == null || tabManager.isPrivate(tab.id)) {
            return false;
        }
        String raw = getSharedPreferences("ks_tab_history", MODE_PRIVATE)
                .getString("h" + tab.id, null);
        if (TextUtils.isEmpty(raw)) {
            return false;
        }
        Parcel parcel = Parcel.obtain();
        try {
            byte[] data = Base64.decode(raw, Base64.NO_WRAP);
            parcel.unmarshall(data, 0, data.length);
            parcel.setDataPosition(0);
            Bundle state = parcel.readBundle(WebView.class.getClassLoader());
            return state != null && view.restoreState(state) != null;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            parcel.recycle();
        }
    }

    private void syncPrivateTabState() {
        privateTabs.clear();
        for (BrowserTab tab : tabManager.getTabs()) {
            if (tabManager.isPrivate(tab.id)) {
                privateTabs.add(tab.id);
                if (privateTabHosts.get(tab.id) == null) {
                    privateTabHosts.put(tab.id, new ArrayList<String>());
                }
            }
        }
        privateTabHosts.keySet().retainAll(privateTabs);
    }

    private void syncActiveTab() {
        if (webContainer == null) {
            return;
        }
        syncPrivateTabState();
        BrowserTab nextActive = tabManager.getActiveTab();
        if (webView != null && lastActiveTabId != -1
                && (nextActive == null || nextActive.id != lastActiveTabId)
                && tabManager.findTab(lastActiveTabId) != null) {
            captureTabPreview(lastActiveTabId, webView);
        }
        removeClosedTabViews();
        BrowserTab tab = tabManager.getActiveTab();
        if (tab == null) {
            webView = null;
            return;
        }
        WebView view = tabViews.get(tab.id);
        boolean tabChanged = tab.id != lastActiveTabId;
        lastActiveTabId = tab.id;
        if (view == null) {
            tab.discarded = false;
            view = createWebView(tab);
            tabViews.put(tab.id, view);
            webContainer.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            tab.loading = true;
            tab.progress = 0;
            if (!restoreTabHistory(view, tab)) {
                loadUrlWithSettings(view, TextUtils.isEmpty(tab.url) ? newTabUrl() : tab.url);
            }
        }
        for (Map.Entry<Integer, WebView> entry : tabViews.entrySet()) {
            entry.getValue().setVisibility(entry.getKey().intValue() == tab.id
                    ? View.VISIBLE : View.GONE);
        }
        for (Map.Entry<WebView, View> entry : errorOverlays.entrySet()) {
            entry.getValue().setVisibility(entry.getKey() == view
                    ? View.VISIBLE : View.GONE);
        }
        webView = view;
        updateChrome(tab.url);
        progressBar.setProgress(tab.progress);
        progressBar.setVisibility(tab.loading ? View.VISIBLE : View.GONE);
        if (tabChanged && !tab.loading && isHomeUrl(tab.url)) {
            view.evaluateJavascript(
                    "window.KSPortalRefreshBookmarks&&window.KSPortalRefreshBookmarks()",
                    null);
        }
        applyScreenSecurity();
    }

    private void rememberPrivateHost(int tabId, String url) {
        if (!privateTabs.contains(tabId)) {
            return;
        }
        String host = SiteSettingsStore.hostOf(url);
        if (TextUtils.isEmpty(host)) {
            return;
        }
        List<String> hosts = privateTabHosts.get(tabId);
        if (hosts == null) {
            hosts = new ArrayList<String>();
            privateTabHosts.put(tabId, hosts);
        }
        if (!hosts.contains(host)) {
            hosts.add(host);
        }
    }

    private void clearPrivateSessionIfDone() {
        if (!privateTabs.isEmpty()) {
            return;
        }
        if (privateTabHosts.isEmpty()) {
            return;
        }
        WebStorage storage = WebStorage.getInstance();
        for (List<String> hosts : privateTabHosts.values()) {
            for (String host : hosts) {
                for (String scheme : new String[]{"https://", "http://"}) {
                    String site = scheme + host;
                    SiteCookies.deleteAll(site);
                    storage.deleteOrigin(site);
                }
            }
        }
        CookieManager.getInstance().flush();
        clearPrivateCache();
        privateTabHosts.clear();
    }

    private void clearPrivateCache() {
        for (WebView view : tabViews.values()) {
            view.clearCache(true);
            break;
        }
    }

    private void clearPrivateTabData(int tabId) {
        List<String> hosts = privateTabHosts.remove(tabId);
        if (hosts != null) {
            WebStorage storage = WebStorage.getInstance();
            for (String host : hosts) {
                for (String scheme : new String[]{"https://", "http://"}) {
                    String site = scheme + host;
                    SiteCookies.deleteAll(site);
                    storage.deleteOrigin(site);
                }
            }
            CookieManager.getInstance().flush();
        }
        WebView view = tabViews.get(tabId);
        if (view != null) {
            view.clearHistory();
        }
    }

    private void clearAllPrivateData() {
        privateTabs.clear();
        for (Integer tabId : new ArrayList<Integer>(privateTabHosts.keySet())) {
            clearPrivateTabData(tabId);
        }
    }

    private void removeClosedTabViews() {
        Iterator<Map.Entry<Integer, WebView>> iterator = tabViews.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, WebView> entry = iterator.next();
            BrowserTab existing = tabManager.findTab(entry.getKey());
            if (existing != null && !existing.discarded) {
                continue;
            }
            int tabId = entry.getKey().intValue();
            WebView closed = entry.getValue();
            TabPreviewStore.remove(tabId);
            VideoSniffer.remove(tabId);
            if (existing != null && !tabManager.isPrivate(tabId)) {
                SharedPreferences.Editor history = getSharedPreferences(
                        "ks_tab_history", MODE_PRIVATE).edit();
                saveTabHistory(history, tabId, closed);
                history.apply();
                existing.discarded = false;
            }
            clearPrivateTabData(tabId);
            pendingPopups.remove(tabId);
            popupPromptShown.remove(tabId);
            Dialog popupDialog = popupDialogs.remove(tabId);
            if (popupDialog != null && popupDialog.isShowing()) {
                popupDialog.dismiss();
            }
            removeErrorOverlay(closed);
            webContainer.removeView(closed);
            closed.removeJavascriptInterface("KSPortalNative");
            closed.removeJavascriptInterface("KSPortalWeb");
            closed.stopLoading();
            closed.destroy();
            privateTabs.remove(tabId);
            appliedMuteState.remove(tabId);
            getSharedPreferences("ks_tab_history", MODE_PRIVATE).edit()
                    .remove("h" + tabId).apply();
            cacheBypassReloads.remove(closed);
            iterator.remove();
        }
        clearPrivateSessionIfDone();
    }

    private void requestDownload(final String url, final String userAgent,
                                 final String contentDisposition, final String mimeType,
                                 final long contentLength) {
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active != null && privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.private_download_blocked);
            return;
        }
        if (url.regionMatches(true, 0, "http://", 0, 7)
                && setting("security_unsafe_downloads", true)) {
            NotificationHelper.securityAlert(this,
                    getString(R.string.notification_security_title),
                    getString(R.string.unsafe_download_message));
            KsDialog.confirm(this, R.string.unsafe_download_title,
                    getString(R.string.unsafe_download_message),
                    R.string.dialog_cancel, R.string.download_continue, false,
                    new KsDialog.Action() {
                        @Override
                        public void run() {
                            continueDownload(url, userAgent, contentDisposition,
                                    mimeType, contentLength);
                        }
                    });
            return;
        }
        continueDownload(url, userAgent, contentDisposition, mimeType, contentLength);
    }

    private void continueDownload(String url, String userAgent, String contentDisposition,
                                  String mimeType, long contentLength) {
        maybeRequestNotificationPermission();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingDownloadUrl = url;
            pendingDownloadUserAgent = userAgent;
            pendingDownloadDisposition = contentDisposition;
            pendingDownloadMime = mimeType;
            pendingDownloadLength = contentLength;
            pendingDownloadReferer = currentUrl;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_WRITE_STORAGE);
            return;
        }
        startDownloadOrConfirm(url, userAgent, contentDisposition, mimeType, contentLength,
                currentUrl);
    }

    private void startDownloadOrConfirm(String url, String userAgent,
                                        String contentDisposition, String mimeType,
                                        long contentLength, String referer) {
        String siteHost = SiteSettingsStore.hostOf(
                TextUtils.isEmpty(referer) ? url : referer);
        if (SiteSettingsStore.getBoolean(this, siteHost,
                SiteSettingsStore.KEY_AUTOMATIC_DOWNLOADS, false)) {
            DownloadRepository repository = DownloadRepository.getInstance(this);
            String fileName = repository.suggestFileName(url, contentDisposition, mimeType);
            startDownloadItem(repository, url, userAgent, contentDisposition, mimeType,
                    contentLength, referer, fileName);
            return;
        }
        showDownloadConfirm(url, userAgent, contentDisposition, mimeType, contentLength,
                referer);
    }

    private void maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && NotificationHelper.notificationsEnabledForDownloads(this)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private void showDownloadConfirm(final String url, final String userAgent,
                                     final String contentDisposition, final String mimeType,
                                     final long contentLength, final String referer) {
        final DownloadRepository repository = DownloadRepository.getInstance(this);
        String suggestedName = repository.suggestFileName(url, contentDisposition, mimeType);
        hideKeyboard();
        urlBar.clearFocus();
        DownloadConfirmDialog.show(this, url, suggestedName, repository.getDisplayPath(),
                new DownloadConfirmDialog.Listener() {
                    @Override
                    public void onDownload(String fileName) {
                        startDownloadItem(repository, url, userAgent, contentDisposition,
                                mimeType, contentLength, referer, fileName);
                    }
                });
    }

    private void startDownloadItem(final DownloadRepository repository, final String url,
                                   final String userAgent, final String contentDisposition,
                                   final String mimeType, final long contentLength,
                                   final String referer, String fileName) {
        DownloadItem item = repository.startDownload(url, userAgent, contentDisposition,
                mimeType, contentLength, referer, fileName);
        if (item.status == DownloadItem.STATUS_FAILED) {
            String message = TextUtils.isEmpty(item.error)
                    ? getString(R.string.download_start_failed) : item.error;
            KsToast.show(MainActivity.this, message, Toast.LENGTH_LONG);
        } else {
            KsToast.show(MainActivity.this,
                    getString(R.string.download_started, item.fileName));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        }
        if (requestCode == REQUEST_NOTIFICATIONS) {
            return;
        }
        if (requestCode == REQUEST_VOICE_PERMISSION) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            boolean pending = voiceSearchPendingPermission;
            voiceSearchPendingPermission = false;
            if (!pending) {
                return;
            }
            if (granted) {
                startPortalSpeechRecognizer();
            } else {
                notifyPortalVoiceError("permission");
                KsToast.show(this, R.string.voice_permission_needed,
                        Toast.LENGTH_LONG);
            }
            return;
        }
        if (requestCode == REQUEST_PERMISSION_CAMERA
                || requestCode == REQUEST_PERMISSION_MICROPHONE) {
            boolean granted = grantResults.length > 0;
            for (int i = 0; i < grantResults.length; i++) {
                if (grantResults[i] != PackageManager.PERMISSION_GRANTED) {
                    granted = false;
                }
            }
            if (pendingPermissionRequest != null) {
                if (granted) {
                    pendingPermissionRequest.grant(pendingPermissionRequest.getResources());
                } else {
                    pendingPermissionRequest.deny();
                }
            }
            clearPendingPermission();
            return;
        }
        if (requestCode == REQUEST_PERMISSION_LOCATION) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            finishGeolocation(granted);
            return;
        }
        if (requestCode != REQUEST_WRITE_STORAGE) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted && pendingDownloadUrl != null) {
            startDownloadOrConfirm(pendingDownloadUrl, pendingDownloadUserAgent,
                    pendingDownloadDisposition, pendingDownloadMime, pendingDownloadLength,
                    pendingDownloadReferer);
        } else {
            KsToast.show(this, R.string.storage_permission_needed, Toast.LENGTH_LONG);
        }
        pendingDownloadUrl = null;
        pendingDownloadUserAgent = null;
        pendingDownloadDisposition = null;
        pendingDownloadMime = null;
        pendingDownloadLength = 0;
        pendingDownloadReferer = null;
    }

    private boolean handleAdvancedResult(int requestCode, int resultCode) {
        if (requestCode == REQUEST_APP_UNLOCK) {
            appUnlocked = resultCode == RESULT_OK;
            if (!appUnlocked) {
                finish();
            }
            return true;
        }
        if (requestCode == REQUEST_PRIVATE_UNLOCK) {
            privatePromptShowing = false;
            if (resultCode == RESULT_OK) {
                privateUnlocked = true;
                Runnable action = pendingPrivateAction;
                pendingPrivateAction = null;
                if (action != null) {
                    action.run();
                }
            } else {
                pendingPrivateAction = null;
                BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
                if (active != null && privateTabs.contains(active.id)) {
                    leavePrivateTab();
                }
            }
            return true;
        }
        if (requestCode == REQUEST_EXTRAS) {
            if (resultCode == ExtrasActivity.RESULT_RELOAD) {
                reloadActiveTabWithSiteSettings();
            } else {
                handleExtrasAction(resultCode);
            }
            return true;
        }
        if (requestCode == REQUEST_DEV_TOOLS) {
            if (resultCode == DeveloperToolsActivity.ACTION_RELOAD) {
                reloadActiveTabWithSiteSettings();
            } else {
                handleDeveloperAction(resultCode);
            }
            return true;
        }
        return false;
    }

    private void handleExtrasAction(int action) {
        switch (action) {
            case ExtrasActivity.ACTION_READ_ALOUD:
                showReadAloudMenu();
                break;
            case ExtrasActivity.ACTION_AUTO_SCROLL:
                toggleAutoScroll();
                break;
            case ExtrasActivity.ACTION_READING_AIDS:
                showReadingAids();
                break;
            case ExtrasActivity.ACTION_NIGHT_DIM:
                showNightDim();
                break;
            case ExtrasActivity.ACTION_READER_STYLE:
                showReaderStyle();
                break;
            case ExtrasActivity.ACTION_COPY_TEXT:
                copyPageText();
                break;
            case ExtrasActivity.ACTION_CLEAN_SHARE:
                showCleanShare();
                break;
            case ExtrasActivity.ACTION_SCREENSHOT:
                captureScreenshot();
                break;
            case ExtrasActivity.ACTION_SHARE_TABS:
                shareAllTabs();
                break;
            case ExtrasActivity.ACTION_NOTES:
                showNotesMenu();
                break;
            case ExtrasActivity.ACTION_IMAGES:
                showImagesMenu();
                break;
            case ExtrasActivity.ACTION_AI_SHARE:
                showAiShare();
                break;
            case ExtrasActivity.ACTION_OPEN_IN_APP:
                openCurrentInApp();
                break;
            case ExtrasActivity.ACTION_SHORTCUT:
                addToHomeScreen();
                break;
            case ExtrasActivity.ACTION_CONVERT:
                convertSelection();
                break;
            case ExtrasActivity.ACTION_QUIET:
                toggleQuietMode();
                break;
            default:
                break;
        }
    }

    private void handleDeveloperAction(int action) {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            if (action != DeveloperToolsActivity.ACTION_RELOAD) {
                KsToast.show(this, R.string.dev_need_page);
            }
            return;
        }
        switch (action) {
            case DeveloperToolsActivity.ACTION_ZAPPER:
                view.evaluateJavascript(PageAssist.zapperScript(), null);
                break;
            case DeveloperToolsActivity.ACTION_STORAGE:
                view.evaluateJavascript(PageAssist.storageScript(),
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                KsDialog.message(MainActivity.this, R.string.dev_storage_title,
                                        formatStorage(value), R.string.dialog_close, null);
                            }
                        });
                break;
            case DeveloperToolsActivity.ACTION_TIMING:
                view.evaluateJavascript(PageAssist.timingsScript(),
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                KsDialog.message(MainActivity.this, R.string.dev_timing_title,
                                        formatTiming(value), R.string.dialog_close, null);
                            }
                        });
                break;
            case DeveloperToolsActivity.ACTION_LINKS:
                view.evaluateJavascript(PageAssist.linksScript(),
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                KsDialog.message(MainActivity.this, R.string.dev_links_title,
                                        formatLinks(value, true), R.string.dialog_close, null);
                            }
                        });
                break;
            case DeveloperToolsActivity.ACTION_HEADINGS:
                view.evaluateJavascript(PageAssist.linksScript(),
                        new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                KsDialog.message(MainActivity.this, R.string.dev_headings_title,
                                        formatLinks(value, false), R.string.dialog_close, null);
                            }
                        });
                break;
            case DeveloperToolsActivity.ACTION_RUN_JS:
                runSavedSnippet(view);
                break;
            case DeveloperToolsActivity.ACTION_RELOAD:
                reloadActiveTabWithSiteSettings();
                break;
            default:
                break;
        }
    }

    private void runSavedSnippet(WebView view) {
        String host = SiteSettingsStore.hostOf(view.getUrl());
        String snippet = AdvancedStore.siteJs(this, host);
        if (TextUtils.isEmpty(snippet)) {
            KsToast.show(this, R.string.dev_js_empty);
            return;
        }
        String script = "(function(){try{" + snippet
                + "\nreturn 'ok';}catch(e){return 'error';}})();";
        view.evaluateJavascript(script, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                boolean ok = value != null && value.contains("ok");
                KsToast.show(MainActivity.this, ok ? R.string.dev_js_ran
                        : R.string.dev_js_failed);
            }
        });
    }

    private String formatStorage(String value) {
        try {
            JSONObject root = new JSONObject(value == null ? "{}" : value);
            StringBuilder builder = new StringBuilder();
            appendStorage(builder, root.optJSONArray("local"), "localStorage");
            appendStorage(builder, root.optJSONArray("session"), "sessionStorage");
            if (root.optBoolean("indexeddb", false)) {
                builder.append("IndexedDB: present\n");
            }
            String error = root.optString("error", "");
            if (!TextUtils.isEmpty(error)) {
                builder.append(error).append('\n');
            }
            return builder.length() == 0
                    ? getString(R.string.dev_storage_empty) : builder.toString().trim();
        } catch (JSONException exception) {
            return getString(R.string.dev_storage_unavailable);
        }
    }

    private void appendStorage(StringBuilder builder, JSONArray items, String title) {
        if (items == null || items.length() == 0) {
            return;
        }
        builder.append(title).append('\n');
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) {
                builder.append("  ").append(item.optString("k"))
                        .append(" = ").append(item.optString("v")).append('\n');
            }
        }
        builder.append('\n');
    }

    private String formatTiming(String value) {
        try {
            JSONArray items = new JSONArray(value == null ? "[]" : value);
            if (items.length() == 0) {
                return getString(R.string.dev_timing_empty);
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) {
                    builder.append(item.optString("name")).append(": ")
                            .append(item.optLong("ms")).append(" ms\n");
                }
            }
            return builder.toString().trim();
        } catch (JSONException exception) {
            return getString(R.string.dev_timing_empty);
        }
    }

    private String formatLinks(String value, boolean links) {
        try {
            JSONObject root = new JSONObject(value == null ? "{}" : value);
            JSONArray items = root.optJSONArray(links ? "links" : "headings");
            if (items == null || items.length() == 0) {
                return getString(R.string.dev_none_found);
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                if (links) {
                    builder.append(item.optString("text")).append('\n')
                            .append(item.optString("href")).append("\n\n");
                } else {
                    builder.append(item.optString("level")).append(' ')
                            .append(item.optString("text")).append('\n');
                }
            }
            return builder.toString().trim();
        } catch (JSONException exception) {
            return getString(R.string.dev_none_found);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (handleAdvancedResult(requestCode, resultCode)) {
            return;
        }
        if (requestCode == REQUEST_VOICE_SEARCH) {
            if (resultCode == RESULT_OK && data != null) {
                java.util.ArrayList<String> results =
                        data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()
                        && !TextUtils.isEmpty(results.get(0))) {
                    String target = resolveUserInput(results.get(0));
                    if (target != null) {
                        openUrlInActiveTab(target);
                    }
                }
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_FILE_CHOOSER) {
            if (fileChooserCallback != null) {
                Uri[] result = null;
                if (resultCode == RESULT_OK && data != null) {
                    ClipData clip = data.getClipData();
                    if (clip != null && clip.getItemCount() > 0) {
                        result = new Uri[clip.getItemCount()];
                        for (int i = 0; i < clip.getItemCount(); i++) {
                            result[i] = clip.getItemAt(i).getUri();
                        }
                    } else if (data.getData() != null) {
                        result = new Uri[]{data.getData()};
                    }
                }
                fileChooserCallback.onReceiveValue(result);
                fileChooserCallback = null;
            }
            return;
        }
        if (requestCode == REQUEST_SITE_SETTINGS && resultCode == RESULT_OK) {
            reloadActiveTabWithSiteSettings();
        }
    }

    private boolean hasRuntimePermission(String permission) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private String[] permissionList(boolean camera, boolean microphone) {
        int size = (camera ? 1 : 0) + (microphone ? 1 : 0);
        String[] permissions = new String[size];
        int index = 0;
        if (camera) {
            permissions[index++] = Manifest.permission.CAMERA;
        }
        if (microphone) {
            permissions[index] = Manifest.permission.RECORD_AUDIO;
        }
        return permissions;
    }

    private void grantPermissionRequest(PermissionRequest request, String[] permissions) {
        if (request == null) {
            return;
        }
        boolean allGranted = true;
        java.util.List<String> missing = new ArrayList<String>();
        for (int i = 0; i < permissions.length; i++) {
            if (hasRuntimePermission(permissions[i])) {
                continue;
            }
            allGranted = false;
            missing.add(permissions[i]);
        }
        if (allGranted) {
            request.grant(request.getResources());
            clearPendingPermission();
            return;
        }
        pendingPermissionRequest = request;
        requestPermissions(missing.toArray(new String[missing.size()]),
                REQUEST_PERMISSION_CAMERA);
    }

    private void clearPendingPermission() {
        pendingPermissionRequest = null;
        pendingPermissionHost = null;
        pendingPermissionKey = null;
    }

    private void grantGeolocation(String origin) {
        if (hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            finishGeolocation(true);
            return;
        }
        requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_PERMISSION_LOCATION);
    }

    private void finishGeolocation(boolean allowed) {
        if (pendingGeoCallback != null && pendingGeoOrigin != null) {
            pendingGeoCallback.invoke(pendingGeoOrigin, allowed, pendingGeoRetain);
        }
        pendingGeoCallback = null;
        pendingGeoOrigin = null;
        pendingGeoRetain = false;
    }

    private void applyImmersive(boolean enabled) {
        View decor = getWindow().getDecorView();
        if (enabled) {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void exitFullscreen() {
        exitFullscreen(false);
    }

    private void exitFullscreen(boolean notifyCallback) {
        if (fullscreenView == null) {
            return;
        }
        ViewGroup root = findViewById(R.id.root);
        View view = fullscreenView;
        fullscreenView = null;
        if (view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
        WebChromeClient.CustomViewCallback callback = fullscreenCallback;
        fullscreenCallback = null;
        boolean wasFullscreen = pageFullscreen;
        pageFullscreen = false;
        if (webContainer != null) {
            webContainer.setVisibility(View.VISIBLE);
        }
        if (wasFullscreen) {
            updateToolbarToggle();
            setToolbarVisible(toolbarAvailable && !toolbarCollapsed);
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersive(false);
        updateMediaButton();
        if (notifyCallback && callback != null) {
            callback.onCustomViewHidden();
        }
    }

    private void updateChrome(String url) {
        if (url == null) {
            url = HOME_URL;
        }
        if (findTarget != null && (findTarget != webView || isHomeUrl(url))) {
            closeFindBar();
        }
        currentUrl = url;
        if (videoSourceSheet != null && tabManager != null
                && videoSourceSheet.tabId() != tabManager.getActiveTabId()) {
            videoSourceSheet.dismiss();
            videoSourceSheet = null;
        }
        boolean home = isHomeUrl(url);
        if (home) {
            toolbarCollapsed = false;
            if (urlBarSearchMode) {
                urlBarSearchMode = false;
                applyUrlBarSearchMode();
            }
        }
        toolbarAvailable = !home;
        updateToolbarToggle();
        setToolbarVisible(!home && !toolbarCollapsed);
        if (!home && !urlBar.hasFocus()) {
            updatingUrlBar = true;
            urlBar.setText(url);
            urlBar.setSelection(urlBar.getText().length());
            updatingUrlBar = false;
            hideSuggestions();
        }
        updateTabCounter();
        updateSiteLogo(url);
        updateMediaButton();
    }

    private void scheduleMediaButtonUpdate() {
        if (mediaUpdatePosted) {
            return;
        }
        mediaUpdatePosted = true;
        mediaHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                mediaUpdatePosted = false;
                updateMediaButton();
            }
        }, 300L);
    }

    private void updateMediaButton() {
        if (mediaButton == null) {
            return;
        }
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        List<VideoSource> sources = tab == null || privateTabs.contains(tab.id)
                ? null : VideoSniffer.snapshot(tab.id);
        boolean show = sources != null && !sources.isEmpty()
                && !isHomeUrl(currentUrl);
        int count = sources == null ? 0 : sources.size();
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) mediaButton.getLayoutParams();
        int bottomMargin = dp(18);
        if (!pageFullscreen && toolbarAtBottom && toolbarTargetVisible) {
            bottomMargin += toolbarHeight;
        }
        if (params.bottomMargin != bottomMargin) {
            params.bottomMargin = bottomMargin;
            mediaButton.setLayoutParams(params);
        }
        if (show) {
            mediaButton.setContentDescription(count == 1
                    ? getString(R.string.media_download_button)
                    : getString(R.string.media_download_button_count, count));
            if (!mediaButtonVisible) {
                mediaButton.setVisibility(View.VISIBLE);
                mediaButton.bringToFront();
                mediaButtonVisible = true;
            }
        } else if (mediaButtonVisible) {
            mediaButton.setContentDescription(getString(R.string.media_download_button));
            mediaButton.setVisibility(View.GONE);
            mediaButtonVisible = false;
        }
    }

    private void openVideoSources() {
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        if (tab == null || privateTabs.contains(tab.id)) {
            return;
        }
        WebView view = tabViews.get(tab.id);
        String url = view != null && !TextUtils.isEmpty(view.getUrl())
                ? view.getUrl() : tab.url;
        if (TextUtils.isEmpty(url) || isHomeUrl(url)) {
            return;
        }
        String title = view == null ? tab.title : view.getTitle();
        scanPageMedia(view, tab.id, url, title);
        if (videoSourceSheet != null) {
            videoSourceSheet.dismiss();
            videoSourceSheet = null;
        }
        String userAgent = view == null
                ? (defaultUserAgent == null ? "" : defaultUserAgent)
                : view.getSettings().getUserAgentString();
        videoSourceSheet = VideoSourceSheet.show(this, tab.id, url, title, userAgent);
    }

    private void updateSiteLogo(String url) {
        if (siteLogo == null) {
            return;
        }
        String host = hostOf(url);
        siteLogo.setTag(host);
        if (host.isEmpty() || isHomeUrl(url)) {
            siteLogo.setImageResource(R.drawable.ic_globe);
            return;
        }
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        if (tab != null && tab.favicon != null && host.equals(tab.faviconHost)) {
            siteLogo.setImageBitmap(tab.favicon);
            return;
        }
        Bitmap cached = faviconLoader == null ? null : faviconLoader.get(host);
        if (cached != null) {
            siteLogo.setImageBitmap(cached);
            return;
        }
        siteLogo.setImageResource(R.drawable.ic_globe);
        if (faviconLoader != null) {
            faviconLoader.load(host, new FaviconLoader.Callback() {
                @Override
                public void onLoaded(String loadedHost, Bitmap bitmap) {
                    if (bitmap == null || siteLogo == null
                            || !loadedHost.equals(siteLogo.getTag())) {
                        return;
                    }
                    siteLogo.setImageBitmap(bitmap);
                }
            });
        }
    }

    private static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        String host = Uri.parse(url).getHost();
        return host == null ? "" : host;
    }

    private void updateTabCounter() {
        if (tabsButton == null || tabManager == null) {
            return;
        }
        int count = tabManager.getTabs().size();
        tabsButton.setText(count > 99 ? "99+" : String.valueOf(count));
        tabsButton.setContentDescription(getResources().getQuantityString(
                R.plurals.tabs_open_count, count, count));
    }

    private void setToolbarVisible(boolean expanded) {
        if (!toolbarAvailable) {
            hideToolbar();
            return;
        }
        if (expanded == toolbarTargetVisible
                && toolbarContainer.getVisibility() == View.VISIBLE) {
            return;
        }
        toolbarTargetVisible = expanded;
        toolbarContainer.animate().cancel();
        if (toolbarContainer.getVisibility() != View.VISIBLE) {
            toolbarContainer.setVisibility(View.VISIBLE);
            toolbarContainer.setTranslationY(hiddenToolbarOffset());
        }
        toolbarContainer.animate()
                .translationY(expanded ? 0f : hiddenToolbarOffset())
                .setDuration(expanded ? 260 : 200)
                .setInterpolator(expanded
                        ? new DecelerateInterpolator() : new AccelerateInterpolator())
                .start();
        progressBar.setTranslationY(!toolbarAtBottom && expanded ? toolbarHeight : 0f);
    }

    private void hideToolbar() {
        toolbarTargetVisible = false;
        toolbarContainer.animate().cancel();
        progressBar.setTranslationY(0f);
        if (toolbarContainer.getVisibility() != View.VISIBLE) {
            return;
        }
        toolbarContainer.animate()
                .translationY(hiddenToolbarOffset())
                .setDuration(180)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        toolbarContainer.setVisibility(View.GONE);
                        toolbarContainer.setTranslationY(0f);
                    }
                })
                .start();
    }

    private void collapseToolbar() {
        if (!toolbarAvailable || toolbarCollapsed) {
            return;
        }
        toolbarCollapsed = true;
        closeFindBar();
        hideKeyboard();
        setUrlBarSearchMode(false);
        urlBar.clearFocus();
        updateToolbarToggle();
        setToolbarVisible(false);
    }

    private void toggleToolbar() {
        if (!toolbarAvailable) {
            return;
        }
        if (toolbarCollapsed) {
            toolbarCollapsed = false;
            updateToolbarToggle();
            setToolbarVisible(true);
        } else {
            collapseToolbar();
        }
    }

    private void updateToolbarToggle() {
        if (!toolbarAvailable) {
            toolbarToggle.setVisibility(View.INVISIBLE);
            return;
        }
        boolean wasVisible = toolbarToggle.getVisibility() == View.VISIBLE;
        toolbarToggle.setVisibility(View.VISIBLE);
        toolbarToggle.setCollapsed(toolbarCollapsed);
        toolbarToggle.setContentDescription(getString(toolbarCollapsed
                ? R.string.expand_toolbar : R.string.collapse_toolbar));
        if (wasVisible) {
            toolbarToggle.setAlpha(1f);
        } else {
            toolbarToggle.setAlpha(0f);
            toolbarToggle.animate().alpha(1f).setDuration(200).start();
        }
    }

    private void applyToolbarPlacement() {
        toolbarAtBottom = ToolbarSettingsStore.isAddressBarBottom(this);
        int gravity = toolbarAtBottom ? Gravity.BOTTOM : Gravity.TOP;
        if (toolbarContainer != null) {
            FrameLayout.LayoutParams params =
                    (FrameLayout.LayoutParams) toolbarContainer.getLayoutParams();
            params.gravity = gravity;
            toolbarContainer.setLayoutParams(params);
            if (toolbarContainer.getVisibility() == View.VISIBLE) {
                toolbarContainer.setTranslationY(toolbarTargetVisible ? 0f : hiddenToolbarOffset());
            }
        }
        if (findBar != null) {
            FrameLayout.LayoutParams params =
                    (FrameLayout.LayoutParams) findBar.getLayoutParams();
            params.gravity = gravity;
            params.topMargin = toolbarAtBottom ? 0 : toolbarHeight;
            params.bottomMargin = toolbarAtBottom ? toolbarHeight : 0;
            findBar.setLayoutParams(params);
        }
    }

    private void applyToolbarStyle() {
        if (toolbarBar != null) {
            toolbarBar.setBackground(ToolbarStyler.toolbarBackground(this));
        }
        if (urlBarContainer != null) {
            urlBarContainer.setBackgroundResource(R.drawable.bg_input_underline);
        }
        if (siteLogo != null) {
            siteLogo.setBackground(ToolbarStyler.buttonBackground(this));
        }
        if (tabsButton != null) {
            tabsButton.setBackground(ToolbarStyler.tabsBackground(this));
        }
        if (menuButton != null) {
            menuButton.setBackground(ToolbarStyler.buttonBackground(this));
        }
        if (findBar != null) {
            findBar.setBackground(ToolbarStyler.toolbarBackground(this));
        }
        if (findInput != null) {
            findInput.setBackgroundResource(R.drawable.bg_input_underline);
        }
        applyUrlBarSearchMode();
        int[] findButtons = {R.id.findPrev, R.id.findNext, R.id.findClose};
        for (int i = 0; i < findButtons.length; i++) {
            View button = findViewById(findButtons[i]);
            if (button != null) {
                button.setBackground(ToolbarStyler.buttonBackground(this));
            }
        }
    }

    private void setUrlBarSearchMode(boolean editing) {
        if (urlBarSearchMode == editing) {
            updateUrlActionState();
            return;
        }
        urlBarSearchMode = editing;
        applyUrlBarSearchMode();
    }

    private void applyUrlBarSearchMode() {
        boolean editing = urlBarSearchMode;
        if (siteLogo != null) {
            siteLogo.setVisibility(!editing
                    && ToolbarSettingsStore.getTopShowLogo(this)
                    ? View.VISIBLE : View.GONE);
        }
        if (tabsButton != null) {
            tabsButton.setVisibility(!editing
                    && ToolbarSettingsStore.getTopShowTabs(this)
                    ? View.VISIBLE : View.GONE);
        }
        if (menuButton != null) {
            menuButton.setVisibility(!editing
                    && ToolbarSettingsStore.getTopShowMenu(this)
                    ? View.VISIBLE : View.GONE);
        }
        if (urlCopyButton != null) {
            urlCopyButton.setVisibility(editing ? View.VISIBLE : View.GONE);
        }
        if (urlClearButton != null) {
            urlClearButton.setVisibility(editing ? View.VISIBLE : View.GONE);
        }
        if (urlBarContainer != null) {
            if (urlBarContainer instanceof ViewGroup) {
                ((ViewGroup) urlBarContainer).setAddStatesFromChildren(true);
            }
            urlBarContainer.refreshDrawableState();
        }
        updateUrlActionState();
    }

    private void updateUrlActionState() {
        if (urlBar == null || urlCopyButton == null || urlClearButton == null) {
            return;
        }
        String text = urlBar.getText() == null ? "" : urlBar.getText().toString();
        boolean hasText = !TextUtils.isEmpty(text);
        boolean canCopy = hasText || !TextUtils.isEmpty(currentUrl);
        urlCopyButton.setEnabled(canCopy);
        urlCopyButton.setAlpha(canCopy ? 1f : 0.4f);
        urlClearButton.setEnabled(hasText);
        urlClearButton.setAlpha(hasText ? 1f : 0.4f);
    }

    private float hiddenToolbarOffset() {
        return toolbarAtBottom ? toolbarHeight : -toolbarHeight;
    }

    private void applyToolbarToggleSettings() {
        if (toolbarToggle == null) {
            return;
        }
        toolbarToggle.setToggleSize(
                ToolbarSettingsStore.getWidthDp(this),
                ToolbarSettingsStore.getHeightDp(this));
        toolbarToggle.setAccentColor(ToolbarSettingsStore.getColor(this));
        boolean moveable = ToolbarSettingsStore.MODE_MOVEABLE.equals(
                ToolbarSettingsStore.getMode(this));
        toolbarToggle.setMoveable(moveable);
        if (moveable) {
            toolbarToggle.restorePosition(
                    ToolbarSettingsStore.getSavedEdge(this),
                    ToolbarSettingsStore.getSavedCenterX(this),
                    ToolbarSettingsStore.getSavedCenterY(this));
        } else {
            toolbarToggle.restorePosition(
                    ToolbarSettingsStore.getDefaultEdge(this), -1f, -1f);
        }
    }

    private void saveTogglePosition() {
        ToolbarSettingsStore.savePosition(this,
                toolbarToggle.getDockEdge(),
                toolbarToggle.getCenterX(),
                toolbarToggle.getCenterY());
    }

    static boolean isHomeUrl(String url) {
        return url != null && url.startsWith(HOME_URL);
    }

    private String newTabUrl() {
        return HomeLayoutStore.homeUrl(this);
    }

    private boolean setting(String key, boolean defaultValue) {
        SharedPreferences preferences = settingsPrefs;
        return preferences == null ? defaultValue : preferences.getBoolean(key, defaultValue);
    }

    private void applyWebSettings(WebSettings settings) {
        settings.setMixedContentMode(setting("security_secure_connections", true)
                ? WebSettings.MIXED_CONTENT_NEVER_ALLOW
                : WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setTextZoom(settingsPrefs == null ? 100
                : Math.max(50, Math.min(200,
                settingsPrefs.getInt("appearance_text_zoom", 100))));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            applyForceDark(settings);
        }
        settings.setMediaPlaybackRequiresUserGesture(!setting("media_autoplay", false));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.setSafeBrowsingEnabled(setting("security_safe_browsing", true));
        }
        String customUserAgent = AdvancedStore.customUserAgent(this);
        if (!TextUtils.isEmpty(customUserAgent)) {
            settings.setUserAgentString(customUserAgent);
        }
    }

    private void applyForceDark(WebSettings settings) {
        int preference = settingsPrefs == null ? -1
                : settingsPrefs.getInt("appearance_force_dark", -1);
        if (Build.VERSION.SDK_INT >= 33) {
            if (preference == 0) {
                settings.setAlgorithmicDarkeningAllowed(false);
            } else if (preference == 1) {
                settings.setAlgorithmicDarkeningAllowed(true);
            }
        }
        settings.setForceDark(preference == 0 ? WebSettings.FORCE_DARK_OFF
                : preference == 1 ? WebSettings.FORCE_DARK_ON
                : WebSettings.FORCE_DARK_AUTO);
    }

    private void applySiteSettings(WebView view, String url) {
        if (view == null) {
            return;
        }
        String host = SiteSettingsStore.hostOf(url);
        WebSettings settings = view.getSettings();
        int defaultZoom = settingsPrefs == null ? 100
                : settingsPrefs.getInt("appearance_text_zoom", 100);
        settings.setTextZoom(SiteSettingsStore.hasTextZoom(this, host)
                ? SiteSettingsStore.getTextZoom(this, host, defaultZoom) : defaultZoom);
        settings.setJavaScriptEnabled(SiteSettingsStore.getBoolean(this, host,
                SiteSettingsStore.KEY_JAVASCRIPT, true));
        boolean allowPopups = SiteSettingsStore.getBoolean(this,
                host, SiteSettingsStore.KEY_POPUPS, false);
        if (allowPopups && AdBlocker.pagePolicy(this, url).popupBlockSuggested) {
            allowPopups = false;
        }
        settings.setJavaScriptCanOpenWindowsAutomatically(allowPopups);
        settings.setMediaPlaybackRequiresUserGesture(
                !SiteSettingsStore.getBoolean(this, host,
                        SiteSettingsStore.KEY_SOUND, false));
        CookieManager.getInstance().setAcceptThirdPartyCookies(view,
                SiteSettingsStore.getBoolean(this, host,
                        SiteSettingsStore.KEY_THIRD_PARTY_COOKIES, true));
        boolean loadImages = SiteSettingsStore.getBoolean(this, host,
                SiteSettingsStore.KEY_IMAGES, true);
        if (AdvancedStore.isDataSaver(this) && isNetworkUrl(url)) {
            loadImages = false;
        }
        settings.setBlockNetworkImage(!loadImages);

        SiteSettingsStore.ScreenSize size = SiteSettingsStore.findSize(this,
                SiteSettingsStore.getScreenSizeId(this, host));
        if (size.width <= 0) {
            if (defaultUserAgent != null) {
                settings.setUserAgentString(defaultUserAgent);
            }
        } else {
            settings.setUserAgentString(userAgentForWidth(size.width));
        }
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        String customUserAgent = AdvancedStore.customUserAgent(this);
        if (!TextUtils.isEmpty(customUserAgent)) {
            settings.setUserAgentString(customUserAgent);
        }
    }

    private String userAgentForWidth(int width) {
        if (width <= 600 && defaultUserAgent != null) {
            return defaultUserAgent;
        }
        if (width < 1100) {
            return SiteSettingsStore.DEFAULT_TABLET_UA;
        }
        return SiteSettingsStore.DEFAULT_DESKTOP_UA;
    }

    private void applyScreenWidth(WebView view, String url) {
        if (view == null || isHomeUrl(url)) {
            return;
        }
        int width = SiteSettingsStore.screenWidth(this, SiteSettingsStore.hostOf(url));
        if (width <= 0) {
            return;
        }
        String script = "(function(){var w=" + width
                + ";var m=document.querySelector('meta[name=viewport]');"
                + "if(!m){m=document.createElement('meta');m.setAttribute('name','viewport');"
                + "(document.head||document.documentElement).appendChild(m);}"
                + "m.setAttribute('content','width='+w);})();";
        view.evaluateJavascript(script, null);
    }

    private void applyAdvancedPageFeatures(WebView view, String url) {
        if (view == null || TextUtils.isEmpty(url) || isHomeUrl(url)) {
            return;
        }
        String host = SiteSettingsStore.hostOf(url);
        if (AdvancedStore.isDeveloperEnabled(this) && !TextUtils.isEmpty(host)) {
            String css = AdvancedStore.siteCss(this, host);
            if (!TextUtils.isEmpty(css)) {
                String script = "(function(){var e=document.getElementById('ks-site-css');"
                        + "if(!e){e=document.createElement('style');e.id='ks-site-css';"
                        + "(document.head||document.documentElement).appendChild(e);}"
                        + "e.textContent=" + JSONObject.quote(css) + ";})();";
                view.evaluateJavascript(script, null);
            }
            String snippet = AdvancedStore.siteJs(this, host);
            if (!TextUtils.isEmpty(snippet) && AdvancedStore.isJsWarningAcknowledged(this)) {
                view.evaluateJavascript("(function(){try{" + snippet
                        + "\n}catch(e){}})();", null);
            }
        }
        if (AdvancedStore.isResumeEnabled(this)) {
            int start = AdvancedStore.readingProgress(this, url);
            view.evaluateJavascript(PageAssist.readingScript(start, true), null);
        }
        if (AdvancedStore.isSelectionEnabled(this)) {
            String[] labels = {
                    getString(R.string.extra_selection_search),
                    getString(R.string.extra_selection_define),
                    getString(R.string.extra_selection_translate),
                    getString(R.string.extra_selection_share),
                    getString(R.string.extra_selection_note),
                    getString(R.string.extra_selection_highlight),
                    getString(R.string.extra_selection_markdown),
                    getString(R.string.extra_selection_convert)};
            view.evaluateJavascript(PageAssist.selectionScript(labels), null);
        }
        JSONArray highlights = AdvancedStore.highlightsForUrl(this, url);
        if (highlights.length() > 0) {
            view.evaluateJavascript(PageAssist.highlightScript(highlights), null);
        }
        view.evaluateJavascript(PageAssist.readerTypographyScript(
                AdvancedStore.readerFont(this), AdvancedStore.readerLine(this),
                AdvancedStore.readerWidth(this), AdvancedStore.readerDyslexic(this)), null);
        if (nightDimStrength > 0) {
            view.evaluateJavascript(PageAssist.nightDimScript(nightDimStrength), null);
        }
    }

    private Map<String, String> requestHeaders() {
        if (!setting("privacy_do_not_track", false)) {
            return null;
        }
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("DNT", "1");
        return headers;
    }

    private void loadUrlWithSettings(WebView view, String url) {
        if (view == null || TextUtils.isEmpty(url)) {
            return;
        }
        url = AdBlocker.cleanNavigationUrl(this, url, view.getUrl());
        applySiteSettings(view, url);
        String target = url;
        boolean upgraded = false;
        if (!isHomeUrl(url) && setting("security_secure_connections", true)
                && target.regionMatches(true, 0, "http://", 0, 7)) {
            String host = SiteSettingsStore.hostOf(target);
            if (!SiteSettingsStore.getBoolean(this, host,
                    SiteSettingsStore.KEY_HTTPS_EXCEPTION, false)) {
                target = "https://" + target.substring(7);
                upgraded = true;
            }
        }
        if (upgraded) {
            secureFallbacks.put(view, url);
        } else {
            secureFallbacks.remove(view);
        }
        removeErrorOverlay(view);
        Map<String, String> headers = requestHeaders();
        if (headers != null && (target.startsWith("http://")
                || target.startsWith("https://"))) {
            view.loadUrl(target, headers);
        } else {
            view.loadUrl(target);
        }
    }

    private void fallbackToInsecure(WebView view, String failingUrl) {
        showLoadError(view, failingUrl, getString(R.string.error_page_network));
    }

    private void showLoadError(final WebView view, final String failingUrl,
                               CharSequence description) {
        if (view == null || TextUtils.isEmpty(failingUrl) || !isNetworkUrl(failingUrl)) {
            return;
        }
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null || tabViews.get(active.id) != view) {
            return;
        }
        removeErrorOverlay(view);
        final String insecure = insecureVersionOf(failingUrl);
        boolean canInsecure = insecure != null
                && setting("security_secure_connections", true);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackground(InnerPageStyler.buildScrim(this));
        int pad = dp(24);
        panel.setPadding(pad, pad, pad, pad);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setBackground(InnerPageStyler.buildBackground(this,
                R.drawable.bg_download_item, InnerPageStyler.currentStyle(this)));
        int contentPad = dp(20);
        content.setPadding(contentPad, contentPad, contentPad, contentPad);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int contentWidth = Math.min(screenWidth - dp(48), dp(480));
        panel.addView(content, new LinearLayout.LayoutParams(
                Math.max(dp(200), contentWidth), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView brand = new TextView(this);
        brand.setText(R.string.error_page_brand);
        brand.setTextColor(0xFFA1A1AA);
        brand.setTextSize(11);
        brand.setLetterSpacing(0.14f);
        brand.setGravity(Gravity.CENTER);
        content.addView(brand);

        TextView title = new TextView(this);
        title.setText(R.string.error_page_title);
        title.setTextColor(0xFFF5F5F5);
        title.setTextSize(25);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(12), 0, 0);
        content.addView(title);

        TextView detail = new TextView(this);
        detail.setText(TextUtils.isEmpty(description)
                ? getString(R.string.error_page_network) : description);
        detail.setTextColor(0xFFA1A1AA);
        detail.setTextSize(14);
        detail.setLineSpacing(0, 1.2f);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, dp(10), 0, 0);
        content.addView(detail);

        TextView address = new TextView(this);
        address.setText(failingUrl);
        address.setTextColor(0xFFA1A1AA);
        address.setTextSize(12);
        address.setGravity(Gravity.CENTER);
        address.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        address.setMaxLines(2);
        address.setPadding(0, dp(16), 0, dp(4));
        content.addView(address);

        Button retry = new Button(this);
        retry.setText(R.string.error_page_retry);
        retry.setAllCaps(false);
        retry.setTextSize(14);
        retry.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        InnerPageStyler.setBackgroundResource(this, retry, R.drawable.bg_primary_button);
        retry.setTextColor(0xFF08090B);
        retry.setMinHeight(0);
        retry.setMinimumHeight(0);
        retry.setStateListAnimator(null);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeErrorOverlay(view);
                Map<String, String> headers = requestHeaders();
                if (headers != null) {
                    view.loadUrl(failingUrl, headers);
                } else {
                    view.loadUrl(failingUrl);
                }
            }
        });
        LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        primaryParams.topMargin = dp(20);
        content.addView(retry, primaryParams);

        if (canInsecure) {
            Button loadInsecure = new Button(this);
            loadInsecure.setText(R.string.error_page_load_insecure);
            loadInsecure.setAllCaps(false);
            loadInsecure.setTextSize(14);
            loadInsecure.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            InnerPageStyler.setBackgroundResource(this, loadInsecure,
                    R.drawable.bg_secondary_button);
            loadInsecure.setTextColor(0xFFF5F5F5);
            loadInsecure.setMinHeight(0);
            loadInsecure.setMinimumHeight(0);
            loadInsecure.setStateListAnimator(null);
            loadInsecure.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String host = SiteSettingsStore.hostOf(failingUrl);
                    SiteSettingsStore.setBoolean(MainActivity.this, host,
                            SiteSettingsStore.KEY_HTTPS_EXCEPTION, true);
                    removeErrorOverlay(view);
                    Map<String, String> headers = requestHeaders();
                    if (headers != null) {
                        view.loadUrl(insecure, headers);
                    } else {
                        view.loadUrl(insecure);
                    }
                }
            });
            LinearLayout.LayoutParams secondaryParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
            secondaryParams.topMargin = dp(10);
            content.addView(loadInsecure, secondaryParams);
        }

        Button back = new Button(this);
        back.setText(R.string.error_page_back);
        back.setAllCaps(false);
        back.setTextSize(14);
        back.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        InnerPageStyler.setBackgroundResource(this, back, R.drawable.bg_secondary_button);
        back.setTextColor(0xFFF5F5F5);
        back.setMinHeight(0);
        back.setMinimumHeight(0);
        back.setStateListAnimator(null);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeErrorOverlay(view);
                if (view.canGoBack()) {
                    view.goBack();
                } else {
                    goHome();
                }
            }
        });
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        backParams.topMargin = dp(10);
        content.addView(back, backParams);

        errorOverlays.put(view, panel);
        webContainer.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        panel.setVisibility(View.VISIBLE);
    }

    private void removeErrorOverlay(WebView view) {
        View overlay = errorOverlays.remove(view);
        if (overlay != null && webContainer != null) {
            webContainer.removeView(overlay);
        }
    }

    private boolean isNetworkUrl(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String insecureVersionOf(String url) {
        if (url == null || !url.startsWith("https://")) {
            return null;
        }
        return "http://" + url.substring(8);
    }

    private void goHome() {
        hideKeyboard();
        setUrlBarSearchMode(false);
        urlBar.clearFocus();
        toolbarCollapsed = false;
        toolbarAvailable = false;
        updateToolbarToggle();
        setToolbarVisible(false);
        if (webView != null) {
            loadUrlWithSettings(webView, newTabUrl());
        }
    }

    private void showSuggestions(String query) {
        String value = query == null ? "" : query.trim();
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        boolean privateTab = active != null && privateTabs.contains(active.id);
        if (!toolbarAvailable || toolbarCollapsed || !urlBar.hasFocus()
                || value.isEmpty()) {
            hideSuggestions();
            return;
        }
        String target = resolveUserInput(value);
        if (TextUtils.isEmpty(target)) {
            hideSuggestions();
            return;
        }
        String engineName = SearchEngine.label(this, SearchEngine.getKey(this));
        boolean address = looksLikeAddress(value);
        List<SuggestionItem> items = new ArrayList<SuggestionItem>();
        Set<String> seenUrls = new HashSet<String>();
        items.add(new SuggestionItem(value,
                address ? getString(R.string.search_suggestion_open)
                        : getString(R.string.search_suggestion_with, engineName),
                target, address ? R.drawable.ic_globe : R.drawable.ic_search));
        seenUrls.add(target);
        if (!privateTab) {
            String needle = value.toLowerCase(Locale.US);
            JSONArray recents = RecentsStore.getAll(this);
            int recentCount = 0;
            for (int i = 0; i < recents.length() && recentCount < 4; i++) {
                JSONObject item = recents.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String name = item.optString("name");
                String url = item.optString("url");
                if ((name.toLowerCase(Locale.US).contains(needle)
                        || url.toLowerCase(Locale.US).contains(needle))
                        && addSuggestion(items, seenUrls,
                                TextUtils.isEmpty(name) ? url : name, url,
                                R.drawable.ic_history)) {
                    recentCount++;
                }
            }
            List<HistoryEntry> history = HistoryRepository.getInstance(this).getEntries();
            for (int i = 0; i < history.size() && items.size() < 7; i++) {
                HistoryEntry entry = history.get(i);
                String name = entry.name == null ? "" : entry.name;
                String url = entry.url == null ? "" : entry.url;
                if (name.toLowerCase(Locale.US).contains(needle)
                        || url.toLowerCase(Locale.US).contains(needle)) {
                    addSuggestion(items, seenUrls,
                            TextUtils.isEmpty(name) ? url : name, url,
                            R.drawable.ic_history);
                }
            }
            if (items.size() < 7) {
                try {
                    JSONArray bookmarks = new JSONArray(
                            BookmarkRepository.getAllDetailed(this));
                    for (int i = 0; i < bookmarks.length() && items.size() < 7; i++) {
                        JSONObject item = bookmarks.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        String name = item.optString("name");
                        String url = item.optString("url");
                        if (name.toLowerCase(Locale.US).contains(needle)
                                || url.toLowerCase(Locale.US).contains(needle)) {
                            addSuggestion(items, seenUrls,
                                    TextUtils.isEmpty(name) ? url : name, url,
                                    R.drawable.ic_bookmark);
                        }
                    }
                } catch (JSONException ignored) {
                }
            }
        }
        renderSuggestions(items);
        if (!privateTab && !address) {
            requestRemoteSuggestions(value);
        }
    }

    private boolean addSuggestion(List<SuggestionItem> items, Set<String> seenUrls,
                                  String title, String url, int iconRes) {
        if (items.size() >= SUGGESTION_LIMIT || TextUtils.isEmpty(url)
                || seenUrls.contains(url)) {
            return false;
        }
        seenUrls.add(url);
        items.add(new SuggestionItem(title, url, url, iconRes));
        return true;
    }

    private boolean looksLikeAddress(String value) {
        if (value == null) {
            return false;
        }
        String text = value.trim();
        return text.startsWith("http://") || text.startsWith("https://")
                || text.matches("^[^\\s/]+\\.[^\\s]{2,}(/.*)?$");
    }

    private void renderSuggestions(List<SuggestionItem> items) {
        suggestionItems.clear();
        suggestionItems.addAll(items);
        View anchor = urlBarContainer != null ? urlBarContainer : urlBar;
        if (suggestionPopup == null) {
            suggestionPopup = new ListPopupWindow(this);
            suggestionPopup.setAnchorView(anchor);
            suggestionPopup.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NOT_NEEDED);
            suggestionPopup.setModal(false);
            suggestionPopup.setBackgroundDrawable(
                    InnerPageStyler.createBackground(this, R.drawable.bg_menu_glass));
            suggestionPopup.setVerticalOffset(dp(6));
            suggestionAdapter = new BaseAdapter() {
                @Override
                public int getCount() {
                    return suggestionItems.size();
                }

                @Override
                public Object getItem(int position) {
                    return position >= 0 && position < suggestionItems.size()
                            ? suggestionItems.get(position) : null;
                }

                @Override
                public long getItemId(int position) {
                    return position;
                }

                @Override
                public View getView(int position, View convertView, ViewGroup parent) {
                    SuggestionViewHolder holder;
                    if (convertView instanceof LinearLayout
                            && convertView.getTag() instanceof SuggestionViewHolder) {
                        holder = (SuggestionViewHolder) convertView.getTag();
                    } else {
                        LinearLayout row = new LinearLayout(MainActivity.this);
                        row.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(12), 0, dp(12), 0);
                        InnerPageStyler.setBackgroundResource(MainActivity.this, row,
                                R.drawable.bg_menu_item);

                        ImageView icon = new ImageView(MainActivity.this);
                        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                                dp(20), dp(20));
                        iconParams.setMarginEnd(dp(12));
                        icon.setLayoutParams(iconParams);
                        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                        icon.setColorFilter(0xFFA1A1AA);
                        icon.setImportantForAccessibility(
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                        row.addView(icon);

                        LinearLayout textColumn = new LinearLayout(MainActivity.this);
                        textColumn.setOrientation(LinearLayout.VERTICAL);
                        textColumn.setLayoutParams(new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                        TextView title = new TextView(MainActivity.this);
                        title.setSingleLine(true);
                        title.setEllipsize(TextUtils.TruncateAt.END);
                        title.setTextSize(14);
                        title.setTextColor(0xFFF5F5F5);
                        textColumn.addView(title);

                        TextView subtitle = new TextView(MainActivity.this);
                        subtitle.setSingleLine(true);
                        subtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                        subtitle.setTextSize(11);
                        subtitle.setTextColor(0xFFA1A1AA);
                        subtitle.setPadding(0, dp(2), 0, 0);
                        textColumn.addView(subtitle);

                        row.addView(textColumn);
                        holder = new SuggestionViewHolder();
                        holder.icon = icon;
                        holder.title = title;
                        holder.subtitle = subtitle;
                        row.setTag(holder);
                        convertView = row;
                    }
                    SuggestionItem item = position >= 0 && position < suggestionItems.size()
                            ? suggestionItems.get(position) : null;
                    if (item != null) {
                        holder.icon.setImageResource(item.iconRes);
                        holder.title.setText(item.title);
                        holder.subtitle.setText(item.subtitle);
                        holder.subtitle.setVisibility(
                                TextUtils.isEmpty(item.subtitle) ? View.GONE : View.VISIBLE);
                    }
                    convertView.setSelected(position == suggestionPosition);
                    return convertView;
                }
            };
            suggestionPopup.setAdapter(suggestionAdapter);
            suggestionPopup.setOnItemClickListener(
                    new android.widget.AdapterView.OnItemClickListener() {
                        @Override
                        public void onItemClick(android.widget.AdapterView<?> parent,
                                                View view, int position, long id) {
                            activateSuggestion(position);
                        }
                    });
        }
        suggestionPosition = -1;
        suggestionAdapter.notifyDataSetChanged();
        int width = anchor.getWidth();
        if (width <= 0) {
            width = getResources().getDisplayMetrics().widthPixels - dp(28);
        }
        suggestionPopup.setWidth(width);
        if (!suggestionPopup.isShowing()) {
            suggestionPopup.show();
        }
    }

    private void activateSuggestion(int position) {
        if (position < 0 || position >= suggestionItems.size()) {
            return;
        }
        String target = suggestionItems.get(position).url;
        if (TextUtils.isEmpty(target)) {
            return;
        }
        updatingUrlBar = true;
        urlBar.setText(target);
        urlBar.setSelection(urlBar.getText().length());
        updatingUrlBar = false;
        hideSuggestions();
        navigateFromBar();
    }

    private void requestRemoteSuggestions(final String query) {
        if (!SuggestionProvider.enabled(this) || query.length() < 2) {
            return;
        }
        final int generation = ++suggestionGeneration;
        if (suggestionFetch != null) {
            suggestionHandler.removeCallbacks(suggestionFetch);
        }
        suggestionFetch = new Runnable() {
            @Override
            public void run() {
                SuggestionProvider.fetch(MainActivity.this, query,
                        new SuggestionProvider.Callback() {
                            @Override
                            public void onSuggestions(List<String> suggestions) {
                                if (generation != suggestionGeneration
                                        || urlBar == null || !urlBar.hasFocus()
                                        || !query.equals(urlBar.getText().toString().trim())) {
                                    return;
                                }
                                appendRemoteSuggestions(suggestions);
                            }
                        });
            }
        };
        suggestionHandler.postDelayed(suggestionFetch, 250);
    }

    private void appendRemoteSuggestions(List<String> suggestions) {
        if (suggestions == null || suggestions.isEmpty()
                || !SuggestionProvider.enabled(this)) {
            return;
        }
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active != null && privateTabs.contains(active.id)) {
            return;
        }
        String engineName = SearchEngine.label(this, SearchEngine.getKey(this));
        Set<String> seenTitles = new HashSet<String>();
        Set<String> seenUrls = new HashSet<String>();
        for (SuggestionItem item : suggestionItems) {
            seenTitles.add(item.title.toLowerCase(Locale.US));
            seenUrls.add(item.url);
        }
        boolean changed = false;
        for (String suggestion : suggestions) {
            if (suggestionItems.size() >= SUGGESTION_LIMIT) {
                break;
            }
            String value = suggestion == null ? "" : suggestion.trim();
            if (value.isEmpty()) {
                continue;
            }
            String key = value.toLowerCase(Locale.US);
            String url = SearchEngine.buildUrl(this, value);
            if (seenTitles.contains(key) || seenUrls.contains(url)) {
                continue;
            }
            seenTitles.add(key);
            seenUrls.add(url);
            suggestionItems.add(new SuggestionItem(value,
                    getString(R.string.search_suggestion_with, engineName),
                    url, R.drawable.ic_search));
            changed = true;
        }
        if (changed && suggestionAdapter != null) {
            suggestionAdapter.notifyDataSetChanged();
        }
    }

    private void selectSuggestion(int position) {
        if (suggestionAdapter != null) {
            suggestionAdapter.notifyDataSetChanged();
        }
        if (suggestionPopup == null) {
            return;
        }
        android.widget.ListView list = suggestionPopup.getListView();
        if (list == null) {
            return;
        }
        list.setSelection(position);
    }

    private void hideSuggestions() {
        suggestionGeneration++;
        if (suggestionFetch != null) {
            suggestionHandler.removeCallbacks(suggestionFetch);
            suggestionFetch = null;
        }
        suggestionPosition = -1;
        if (suggestionPopup != null && suggestionPopup.isShowing()) {
            suggestionPopup.dismiss();
        }
        if (!suggestionItems.isEmpty()) {
            suggestionItems.clear();
            if (suggestionAdapter != null) {
                suggestionAdapter.notifyDataSetChanged();
            }
        }
    }

    private void navigateFromBar() {
        String target = resolveUserInput(urlBar.getText().toString());
        if (target == null || webView == null) {
            return;
        }
        hideKeyboard();
        urlBar.clearFocus();
        loadUrlWithSettings(webView, target);
    }

    private String resolveUserInput(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        String keywordUrl = SearchEngine.keywordUrl(this, value);
        if (keywordUrl != null) {
            return keywordUrl;
        }
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            if (value.matches("^[^\\s/]+\\.[^\\s]{2,}(/.*)?$")) {
                value = "https://" + value;
            } else {
                value = SearchEngine.buildUrl(this, value);
            }
        }
        return value;
    }

    private void showToolsMenu() {
        final int[] ids = new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14};
        int[] labels = new int[]{
                R.string.tool_print,
                R.string.tool_reader,
                R.string.tool_save_page,
                R.string.tool_text_size,
                R.string.tool_dark_mode,
                R.string.tool_voice_search,
                R.string.tool_private_tab,
                R.string.tool_add_home,
                R.string.tool_autoplay,
                R.string.tool_reopen_tab,
                R.string.tool_mute_site,
                R.string.tool_translate,
                R.string.tool_extras,
                R.string.tool_dev_tools};
        int[] icons = new int[]{
                R.drawable.ic_menu_share,
                R.drawable.ic_menu_open,
                R.drawable.ic_file_download,
                R.drawable.ic_screen_size,
                R.drawable.ic_settings,
                R.drawable.ic_search,
                R.drawable.ic_add,
                R.drawable.ic_home,
                R.drawable.ic_play,
                R.drawable.ic_menu_reload,
                R.drawable.ic_volume_off,
                R.drawable.ic_globe,
                R.drawable.ic_menu_open,
                R.drawable.ic_settings};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[ids.length];
        for (int i = 0; i < ids.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true)
                    .rowHeight(35).fillWidth();
        }
        KsDialog.menu(this, R.string.tools_title, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        switch (ids[index]) {
                            case 1:
                                printPage();
                                break;
                            case 2:
                                toggleReaderMode();
                                break;
                            case 3:
                                savePageOffline();
                                break;
                            case 4:
                                chooseTextSize();
                                break;
                            case 5:
                                chooseDarkMode();
                                break;
                            case 6:
                                startVoiceSearch();
                                break;
                            case 7:
                                openCurrentInPrivateTab();
                                break;
                            case 8:
                                addToHomeScreen();
                                break;
                            case 9:
                                toggleAutoplay();
                                break;
                            case 10:
                                reopenClosedTab();
                                break;
                            case 11:
                                toggleMuteSite();
                                break;
                            case 12:
                                translatePage();
                                break;
                            case 13:
                                openExtras();
                                break;
                            case 14:
                                openDeveloperTools();
                                break;
                            default:
                                break;
                        }
                    }
                }, false, null, null);
    }

    private void openExtras() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        Intent intent = new Intent(this, ExtrasActivity.class);
        intent.putExtra(ExtrasActivity.EXTRA_URL, view.getUrl());
        intent.putExtra(ExtrasActivity.EXTRA_TITLE,
                view.getTitle() == null ? "" : view.getTitle());
        startActivityForResult(intent, REQUEST_EXTRAS);
    }

    private void openDeveloperTools() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        Intent intent = new Intent(this, DeveloperToolsActivity.class);
        intent.putExtra(DeveloperToolsActivity.EXTRA_URL, view.getUrl());
        intent.putExtra(DeveloperToolsActivity.EXTRA_TITLE,
                view.getTitle() == null ? "" : view.getTitle());
        intent.putExtra(DeveloperToolsActivity.EXTRA_UA,
                view.getSettings().getUserAgentString());
        intent.putExtra(DeveloperToolsActivity.EXTRA_DEFAULT_UA,
                defaultUserAgent == null ? "" : defaultUserAgent);
        intent.putExtra(DeveloperToolsActivity.EXTRA_REFERER,
                previousPageUrl == null ? "" : previousPageUrl);
        startActivityForResult(intent, REQUEST_DEV_TOOLS);
    }

    private void showReadAloudMenu() {
        if (readAloud == null) {
            return;
        }
        int[] labels = {R.string.extra_read_start, R.string.extra_read_stop,
                R.string.extra_read_speed, R.string.extra_read_voice};
        int[] icons = {R.drawable.ic_play, R.drawable.ic_pause,
                R.drawable.ic_sort, R.drawable.ic_volume_up};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_read_title, new int[]{1, 2, 3, 4}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 0) {
                            startReadAloud();
                        } else if (index == 1) {
                            readAloud.stop();
                            KsToast.show(MainActivity.this, R.string.extra_read_stop);
                        } else if (index == 2) {
                            chooseReadAloudSpeed();
                        } else {
                            chooseReadAloudVoice();
                        }
                    }
                });
    }

    private void startReadAloud() {
        final WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.extractSpeechScript(),
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        String text = decodeJsString(value);
                        if (TextUtils.isEmpty(text)) {
                            KsToast.show(MainActivity.this, R.string.extra_read_empty);
                            return;
                        }
                        if (readAloud == null) {
                            return;
                        }
                        boolean started = readAloud.speak(text, readAloudRate,
                                new ReadAloudController.Listener() {
                                    @Override
                                    public void onFinished() {
                                    }

                                    @Override
                                    public void onUnavailable() {
                                        runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                KsToast.show(MainActivity.this,
                                                        R.string.extra_read_unavailable);
                                            }
                                        });
                                    }
                                });
                        if (started) {
                            KsToast.show(MainActivity.this, R.string.extra_read_start);
                        }
                    }
                });
    }

    private void chooseReadAloudSpeed() {
        final float[] values = {0.75f, 1f, 1.25f, 1.5f};
        int[] labels = {R.string.extra_speed_075, R.string.extra_speed_100,
                R.string.extra_speed_125, R.string.extra_speed_150};
        int checked = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == readAloudRate) {
                checked = i;
            }
        }
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], R.drawable.ic_sort, true)
                    .checked(i == checked);
        }
        KsDialog.menu(this, R.string.extra_read_speed, new int[]{1, 2, 3, 4}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        readAloudRate = values[index];
                    }
                });
    }

    private void chooseReadAloudVoice() {
        if (readAloud == null) {
            return;
        }
        readAloud.ensureReady(new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        showReadAloudVoices();
                    }
                });
            }
        });
    }

    private void showReadAloudVoices() {
        if (readAloud == null || isFinishing() || isDestroyed()) {
            return;
        }
        if (readAloud.isUnavailable()) {
            KsToast.show(this, R.string.extra_read_unavailable);
            return;
        }
        List<android.speech.tts.Voice> voices = readAloud.voices();
        if (voices.isEmpty()) {
            KsToast.show(this, R.string.extra_read_voice_missing);
            return;
        }
        final List<android.speech.tts.Voice> choices =
                new ArrayList<android.speech.tts.Voice>(voices);
        CharSequence[] labels = new CharSequence[choices.size() + 1];
        labels[0] = getString(R.string.extra_read_voice_default);
        for (int i = 0; i < choices.size(); i++) {
            labels[i + 1] = readAloud.voiceLabel(choices.get(i));
        }
        KsDialog.choose(this, getString(R.string.extra_read_voice), labels,
                R.drawable.ic_volume_up, -1, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (readAloud != null) {
                            readAloud.setVoice(index == 0 ? null : choices.get(index - 1));
                        }
                    }
                });
    }

    private void toggleAutoScroll() {
        final WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.autoScrollScript(60),
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        boolean started = value != null && value.contains("started");
                        KsToast.show(MainActivity.this, started
                                ? R.string.extra_auto_started : R.string.extra_auto_stopped);
                    }
                });
    }

    private void showReadingAids() {
        int[] labels = {R.string.extra_bionic, R.string.extra_focus};
        int[] icons = {R.drawable.ic_page_style, R.drawable.ic_search};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_reading_aids_title, new int[]{1, 2}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        WebView view = webView;
                        if (view == null) {
                            return;
                        }
                        final boolean bionic = index == 0;
                        String script = bionic ? PageAssist.bionicScript()
                                : PageAssist.focusScript();
                        view.evaluateJavascript(script, new ValueCallback<String>() {
                            @Override
                            public void onReceiveValue(String value) {
                                String result = decodeJsString(value);
                                int message;
                                if (bionic) {
                                    if ("empty".equals(result)) {
                                        message = R.string.extra_bionic_empty;
                                    } else if ("on".equals(result)) {
                                        message = R.string.extra_bionic_on;
                                    } else if ("off".equals(result)) {
                                        message = R.string.extra_bionic_off;
                                    } else {
                                        message = R.string.extra_bionic_empty;
                                    }
                                } else {
                                    message = "off".equals(result)
                                            ? R.string.extra_focus_off : R.string.extra_focus_on;
                                }
                                KsToast.show(MainActivity.this, message);
                            }
                        });
                    }
                });
    }

    private void showNightDim() {
        KsDialog.seek(this, getString(R.string.extra_night_title), nightDimStrength, 45,
                new KsDialog.SeekAction() {
                    @Override
                    public void onValue(int value, boolean committed) {
                        nightDimStrength = value;
                        applyNightDim(value);
                        if (committed) {
                            settingsPrefs.edit().putInt("extra_night_dim", value).apply();
                        }
                    }
                });
    }

    private void applyNightDim(int strength) {
        WebView view = webView;
        if (view != null) {
            view.evaluateJavascript(PageAssist.nightDimScript(strength), null);
        }
    }

    private void showReaderStyle() {
        int[] labels = {R.string.extra_reader_font, R.string.extra_reader_line,
                R.string.extra_reader_width, R.string.extra_reader_dyslexic};
        int[] icons = {R.drawable.ic_page_style, R.drawable.ic_page_style,
                R.drawable.ic_page_style, R.drawable.ic_page_style};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_reader_title, new int[]{1, 2, 3, 4}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 0) {
                            chooseReaderFont();
                        } else if (index == 1) {
                            chooseReaderLine();
                        } else if (index == 2) {
                            chooseReaderWidth();
                        } else {
                            applyReaderStyle(AdvancedStore.readerFont(MainActivity.this),
                                    AdvancedStore.readerLine(MainActivity.this),
                                    AdvancedStore.readerWidth(MainActivity.this),
                                    !AdvancedStore.readerDyslexic(MainActivity.this));
                        }
                    }
                });
    }

    private void chooseReaderFont() {
        int[] labels = {R.string.extra_reader_sans, R.string.extra_reader_serif,
                R.string.extra_reader_mono};
        String currentFont = AdvancedStore.readerFont(this);
        int checked = "serif".equals(currentFont) ? 1 : "mono".equals(currentFont) ? 2 : 0;
        KsDialog.choose(this, getString(R.string.extra_reader_font), new CharSequence[]{
                getString(labels[0]), getString(labels[1]), getString(labels[2])},
                R.drawable.ic_page_style, checked, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        String font = index == 1 ? "serif" : index == 2 ? "mono" : "sans";
                        applyReaderStyle(font, AdvancedStore.readerLine(MainActivity.this),
                                AdvancedStore.readerWidth(MainActivity.this),
                                AdvancedStore.readerDyslexic(MainActivity.this));
                    }
                });
    }

    private void chooseReaderLine() {
        final String[] values = {"1.5", "1.75", "2.0"};
        int[] labels = {R.string.extra_reader_line_tight, R.string.extra_reader_line_normal,
                R.string.extra_reader_line_loose};
        String currentLine = AdvancedStore.readerLine(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(currentLine)) {
                checked = i;
                break;
            }
        }
        KsDialog.choose(this, getString(R.string.extra_reader_line), new CharSequence[]{
                getString(labels[0]), getString(labels[1]), getString(labels[2])},
                R.drawable.ic_page_style, checked, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        applyReaderStyle(AdvancedStore.readerFont(MainActivity.this),
                                values[index], AdvancedStore.readerWidth(MainActivity.this),
                                AdvancedStore.readerDyslexic(MainActivity.this));
                    }
                });
    }

    private void chooseReaderWidth() {
        final int[] values = {620, 760, 1000};
        int[] labels = {R.string.extra_reader_narrow, R.string.extra_reader_medium,
                R.string.extra_reader_wide};
        int currentWidth = AdvancedStore.readerWidth(this);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == currentWidth) {
                checked = i;
                break;
            }
        }
        KsDialog.choose(this, getString(R.string.extra_reader_width), new CharSequence[]{
                getString(labels[0]), getString(labels[1]), getString(labels[2])},
                R.drawable.ic_page_style, checked, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        applyReaderStyle(AdvancedStore.readerFont(MainActivity.this),
                                AdvancedStore.readerLine(MainActivity.this), values[index],
                                AdvancedStore.readerDyslexic(MainActivity.this));
                    }
                });
    }

    private void applyReaderStyle(String font, String line, int width, boolean dyslexic) {
        AdvancedStore.setReaderStyle(this, font, line, width, dyslexic);
        WebView view = webView;
        if (view != null) {
            view.evaluateJavascript(PageAssist.readerTypographyScript(font, line, width,
                    dyslexic), null);
        }
        KsToast.show(this, R.string.extra_reader_saved);
    }

    private void copyPageText() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.extractTextScript(),
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        String text = decodeJsString(value);
                        if (TextUtils.isEmpty(text)) {
                            KsToast.show(MainActivity.this, R.string.extra_copy_text_empty);
                            return;
                        }
                        copyPlainText(text);
                        KsToast.show(MainActivity.this, R.string.extra_copy_text_done);
                    }
                });
    }

    private void showCleanShare() {
        final WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        int[] labels = {R.string.extra_clean_copy, R.string.extra_markdown_copy,
                R.string.extra_clean_send, R.string.extra_markdown_send};
        int[] icons = {R.drawable.ic_menu_copy, R.drawable.ic_menu_copy,
                R.drawable.ic_menu_share, R.drawable.ic_menu_share};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_clean_title, new int[]{1, 2, 3, 4}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        String clean = AdBlocker.cleanNavigationUrl(MainActivity.this,
                                view.getUrl(), previousPageUrl);
                        String title = view.getTitle() == null ? "" : view.getTitle();
                        String markdown = "[" + title + "](" + clean + ")";
                        if (index == 0) {
                            copyPlainText(clean);
                        } else if (index == 1) {
                            copyPlainText(markdown);
                        } else if (index == 2) {
                            shareText(clean);
                        } else {
                            shareText(markdown);
                        }
                    }
                });
    }

    private static final int PREVIEW_MAX_WIDTH_PX = 360;

    private void captureTabPreview(int tabId, WebView view) {
        if (view == null || view.getVisibility() != View.VISIBLE
                || privateTabs.contains(tabId)) {
            return;
        }
        String url = view.getUrl();
        if (TextUtils.isEmpty(url) || "about:blank".equals(url)) {
            return;
        }
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        try {
            float scale = Math.min(1f, (float) PREVIEW_MAX_WIDTH_PX / width);
            int previewWidth = Math.max(1, Math.round(width * scale));
            int previewHeight = Math.max(1, Math.round(height * scale));
            Bitmap bitmap = Bitmap.createBitmap(previewWidth, previewHeight,
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            view.draw(canvas);
            TabPreviewStore.put(tabId, bitmap);
        } catch (RuntimeException ignored) {
        }
    }

    private void scheduleTabPreview(final int tabId, final WebView view) {
        if (view == null || privateTabs.contains(tabId)) {
            return;
        }
        view.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (webContainer == null || tabManager == null
                        || tabManager.findTab(tabId) == null
                        || tabViews.get(tabId) != view) {
                    return;
                }
                captureTabPreview(tabId, view);
            }
        }, 450);
    }

    private void captureScreenshot() {
        WebView view = webView;
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (view == null || active == null || isHomeUrl(view.getUrl())) {
            return;
        }
        if (privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.extra_screenshot_private);
            return;
        }
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) {
            KsToast.show(this, R.string.extra_screenshot_failed);
            return;
        }
        try {
            final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            view.draw(canvas);
            int[] labels = {R.string.extra_screenshot_save,
                    R.string.extra_screenshot_share};
            int[] icons = {R.drawable.ic_file_download, R.drawable.ic_menu_share};
            KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
            for (int i = 0; i < labels.length; i++) {
                actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
            }
            KsDialog.menu(this, R.string.extra_screenshot, new int[]{1, 2}, actions,
                    new KsDialog.ChoiceAction() {
                        @Override
                        public void run(int index) {
                            if (index == 0) {
                                saveScreenshot(bitmap);
                            } else {
                                shareScreenshot(bitmap);
                            }
                        }
                    });
        } catch (Exception exception) {
            KsToast.show(this, R.string.extra_screenshot_failed);
        }
    }

    private void saveScreenshot(Bitmap bitmap) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            String referer = webView == null ? "" : webView.getUrl();
            DownloadItem item = DownloadRepository.getInstance(this).saveBytes(
                    output.toByteArray(), "screenshot-" + System.currentTimeMillis() + ".png",
                    "image/png", referer);
            KsToast.show(this, item == null ? R.string.extra_screenshot_failed
                    : R.string.extra_screenshot_saved);
        } catch (Exception exception) {
            KsToast.show(this, R.string.extra_screenshot_failed);
        } finally {
            bitmap.recycle();
        }
    }

    private void shareScreenshot(Bitmap bitmap) {
        File file = null;
        try {
            File directory = new File(getCacheDir(), "shared");
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new java.io.IOException("no cache");
            }
            file = new File(directory, "screenshot-" + System.currentTimeMillis() + ".png");
            java.io.FileOutputStream output = new java.io.FileOutputStream(file);
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw new java.io.IOException("compress failed");
                }
            } finally {
                output.close();
            }
            Uri uri = DownloadFileProvider.getUriForFile(this, file);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("image/png");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share,
                    getString(R.string.extra_screenshot_share)));
        } catch (Exception exception) {
            if (file != null) {
                file.delete();
            }
            KsToast.show(this, R.string.extra_screenshot_share_failed);
        } finally {
            bitmap.recycle();
        }
    }

    private void shareAllTabs() {
        CharSequence[] labels = {
                getString(R.string.dialog_copy) + " " + getString(R.string.extra_tabs_text),
                getString(R.string.action_share) + " " + getString(R.string.extra_tabs_text),
                getString(R.string.dialog_copy) + " " + getString(R.string.extra_tabs_urls),
                getString(R.string.action_share) + " " + getString(R.string.extra_tabs_urls),
                getString(R.string.dialog_copy) + " " + getString(R.string.extra_tabs_json),
                getString(R.string.action_share) + " " + getString(R.string.extra_tabs_json),
                getString(R.string.dialog_copy) + " " + getString(R.string.extra_tabs_markdown),
                getString(R.string.action_share) + " " + getString(R.string.extra_tabs_markdown)};
        int[] icons = new int[labels.length];
        for (int i = 0; i < icons.length; i++) {
            icons[i] = i % 2 == 0 ? R.drawable.ic_menu_copy : R.drawable.ic_menu_share;
        }
        KsDialog.choose(this, getString(R.string.extra_tabs_title), labels, icons, -1,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        String text = tabsAsText(index / 2);
                        if (TextUtils.isEmpty(text)) {
                            KsToast.show(MainActivity.this, R.string.extra_tabs_empty);
                        } else if (index % 2 == 0) {
                            copyPlainText(text);
                        } else {
                            shareText(text);
                        }
                    }
                });
    }

    private String tabsAsText(int format) {
        List<BrowserTab> tabs = tabManager == null ? new ArrayList<BrowserTab>()
                : tabManager.getTabs();
        StringBuilder builder = new StringBuilder();
        JSONArray json = new JSONArray();
        for (BrowserTab tab : tabs) {
            if (tabManager.isPrivate(tab.id)) {
                continue;
            }
            String title = TextUtils.isEmpty(tab.title) ? tab.url : tab.title;
            if (format == 0) {
                builder.append(title).append('\n').append(tab.url).append("\n\n");
            } else if (format == 1) {
                builder.append(tab.url).append('\n');
            } else if (format == 2) {
                JSONObject item = new JSONObject();
                try {
                    item.put("title", title);
                    item.put("url", tab.url);
                } catch (JSONException ignored) {
                }
                json.put(item);
            } else {
                builder.append("- [").append(title).append("](").append(tab.url)
                        .append(")\n");
            }
        }
        if (format == 2) {
            return json.length() == 0 ? "" : json.toString();
        }
        return builder.toString().trim();
    }

    private void showNotesMenu() {
        int[] labels = {R.string.extra_notes_page, R.string.extra_notes_site,
                R.string.extra_note_add};
        int[] icons = {R.drawable.ic_page_style, R.drawable.ic_globe,
                R.drawable.ic_add};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_notes_title, new int[]{1, 2, 3}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 0) {
                            showNotesFor(false);
                        } else if (index == 1) {
                            showNotesFor(true);
                        } else {
                            addNoteForSelection(null);
                        }
                    }
                });
    }

    private void showNotesFor(boolean site) {
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null || privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.extra_note_in_private);
            return;
        }
        String host = SiteSettingsStore.hostOf(active.url);
        final JSONArray notes = site ? AdvancedStore.notesForHost(this, host)
                : AdvancedStore.notesForUrl(this, active.url);
        if (notes.length() == 0) {
            KsToast.show(this, R.string.extra_notes_empty);
            return;
        }
        CharSequence[] labels = new CharSequence[notes.length()];
        for (int i = 0; i < notes.length(); i++) {
            JSONObject item = notes.optJSONObject(i);
            String quote = item == null ? "" : item.optString("q");
            String note = item == null ? "" : item.optString("n");
            if (quote.length() > 80) {
                quote = quote.substring(0, 80) + "…";
            }
            labels[i] = TextUtils.isEmpty(note) ? quote : quote + " — " + note;
        }
        final boolean siteWide = site;
        KsDialog.choose(this, getString(R.string.extra_notes_title), labels,
                R.drawable.ic_edit, -1, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        showNoteActions(notes.optJSONObject(index), siteWide);
                    }
                });
    }

    private void showNoteActions(final JSONObject note, final boolean siteWide) {
        if (note == null) {
            return;
        }
        final long id = note.optLong("id");
        final String quote = note.optString("q");
        final String text = note.optString("n");
        final String url = note.optString("u");
        int[] labels = {R.string.dialog_copy, R.string.action_share,
                R.string.extra_note_delete};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[]{
                new KsDialog.MenuAction(labels[0], R.drawable.ic_menu_copy, true),
                new KsDialog.MenuAction(labels[1], R.drawable.ic_menu_share, true),
                new KsDialog.MenuAction(labels[2], R.drawable.ic_delete, true)
                        .destructive()
        };
        KsDialog.menu(this, R.string.extra_notes_title, new int[]{1, 2, 3}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 0) {
                            StringBuilder builder = new StringBuilder("“")
                                    .append(quote).append("”");
                            if (!TextUtils.isEmpty(text)) {
                                builder.append("\n").append(text);
                            }
                            copyPlainText(builder.toString());
                        } else if (index == 1) {
                            StringBuilder builder = new StringBuilder("“")
                                    .append(quote).append("”");
                            if (!TextUtils.isEmpty(text)) {
                                builder.append("\n").append(text);
                            }
                            if (!TextUtils.isEmpty(url)) {
                                builder.append("\n\n").append(url);
                            }
                            shareText(builder.toString());
                        } else {
                            KsDialog.confirmDanger(MainActivity.this,
                                    R.string.extra_note_delete, "“" + quote + "”",
                                    R.string.dialog_cancel, R.string.extra_note_delete,
                                    new KsDialog.Action() {
                                        @Override
                                        public void run() {
                                            AdvancedStore.deleteNote(MainActivity.this, id);
                                            refreshHighlights();
                                            KsToast.show(MainActivity.this,
                                                    R.string.extra_note_deleted);
                                            showNotesFor(siteWide);
                                        }
                                    });
                        }
                    }
                });
    }

    private void refreshHighlights() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl())
                || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.highlightScript(
                AdvancedStore.highlightsForUrl(this, view.getUrl())), null);
    }

    private void addNoteForSelection(final String preset) {
        final BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null || privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.extra_note_in_private);
            return;
        }
        if (preset == null) {
            WebView view = tabViews.get(active.id);
            if (view == null) {
                return;
            }
            view.evaluateJavascript(PageAssist.selectionTextScript(),
                    new ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            String selected = decodeJsString(value).trim();
                            if (selected.isEmpty()) {
                                KsToast.show(MainActivity.this,
                                        R.string.extra_selection_empty);
                            } else {
                                addNoteForSelection(selected);
                            }
                        }
                    });
            return;
        }
        KsDialog.input(this, R.string.extra_note_quote, preset, R.string.extra_note_quote,
                R.string.dialog_ok, InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String quote) {
                        String clean = quote == null ? "" : quote.trim();
                        if (clean.isEmpty()) {
                            return false;
                        }
                        promptNoteForQuote(clean);
                        return true;
                    }
                });
    }

    private void promptNoteForQuote(final String quote) {
        final BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null || privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.extra_note_in_private);
            return;
        }
        final String url = active.url;
        final String host = SiteSettingsStore.hostOf(url);
        KsDialog.input(this, R.string.extra_note_add, "", R.string.extra_note_hint,
                R.string.dialog_ok, InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String note) {
                        AdvancedStore.addNote(MainActivity.this, url, host, quote,
                                note == null ? "" : note, false);
                        KsToast.show(MainActivity.this, R.string.extra_note_saved);
                        return true;
                    }
                });
    }

    private void showImagesMenu() {
        final WebView view = webView;
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active != null && privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.private_download_blocked);
            return;
        }
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.collectImagesScript(),
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        try {
                            JSONArray images = new JSONArray(value == null ? "[]" : value);
                            if (images.length() == 0) {
                                KsToast.show(MainActivity.this, R.string.extra_images_empty);
                                return;
                            }
                            final List<String> urls = new ArrayList<String>();
                            CharSequence[] labels = new CharSequence[images.length()];
                            for (int i = 0; i < images.length(); i++) {
                                JSONObject item = images.optJSONObject(i);
                                String src = item == null ? "" : item.optString("src");
                                String alt = item == null ? "" : item.optString("alt");
                                urls.add(src);
                                labels[i] = TextUtils.isEmpty(alt) ? src : alt;
                            }
                            KsDialog.multiChoice(MainActivity.this,
                                    getString(R.string.extra_images_title), labels, null,
                                    R.drawable.ic_image,
                                    R.string.dialog_cancel,
                                    R.string.download_confirm_action,
                                    new KsDialog.MultiChoiceAction() {
                                        @Override
                                        public void run(boolean[] checked) {
                                            int count = 0;
                                            String userAgent = view.getSettings()
                                                    .getUserAgentString();
                                            String pageUrl = view.getUrl();
                                            DownloadRepository repository =
                                                    DownloadRepository.getInstance(MainActivity.this);
                                            for (int i = 0; i < checked.length; i++) {
                                                if (!checked[i] || i >= urls.size()) {
                                                    continue;
                                                }
                                                DownloadItem item = repository.startDownload(
                                                        urls.get(i), userAgent, null,
                                                        "image/*", -1, pageUrl);
                                                if (item != null) {
                                                    count++;
                                                }
                                            }
                                            if (count == 0) {
                                                KsToast.show(MainActivity.this,
                                                        R.string.extra_images_none_selected);
                                            } else {
                                                KsToast.show(MainActivity.this,
                                                        getString(R.string.extra_images_queued,
                                                                count));
                                            }
                                        }
                                    });
                        } catch (JSONException exception) {
                            KsToast.show(MainActivity.this, R.string.extra_images_empty);
                        }
                    }
                });
    }

    private void showAiShare() {
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        final WebView view = webView;
        if (active == null || view == null || TextUtils.isEmpty(view.getUrl())
                || isHomeUrl(view.getUrl())) {
            return;
        }
        final String title = view.getTitle() == null ? "" : view.getTitle();
        final String text = title + "\n" + view.getUrl();
        int[] labels = {R.string.extra_ai_copy, R.string.extra_ai_send};
        int[] icons = {R.drawable.ic_menu_copy, R.drawable.ic_menu_share};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true);
        }
        KsDialog.menu(this, R.string.extra_ai_title, new int[]{1, 2}, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 0) {
                            copyPlainText(text);
                        } else {
                            shareText(text);
                        }
                    }
                });
    }

    private void openCurrentInApp() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(view.getUrl()));
            startActivity(Intent.createChooser(intent,
                    getString(R.string.extra_open_app_title)));
        } catch (Exception exception) {
            KsToast.show(this, R.string.extra_open_app_failed);
        }
    }

    private void convertSelection() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            showConvertDialog("");
            return;
        }
        view.evaluateJavascript(PageAssist.selectionTextScript(),
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        String selected = decodeJsString(value).trim();
                        showConvertDialog(selected);
                    }
                });
    }

    private void showConvertDialog(String initial) {
        KsDialog.input(this, R.string.extra_convert_title, initial,
                R.string.extra_convert_hint, R.string.dialog_ok,
                InputType.TYPE_CLASS_TEXT, new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String value) {
                        String result = UnitConverter.convert(value);
                        if (result == null) {
                            KsToast.show(MainActivity.this, R.string.extra_convert_invalid);
                            return false;
                        }
                        KsDialog.message(MainActivity.this, R.string.extra_convert_title,
                                result, R.string.dialog_copy, new KsDialog.Action() {
                                    @Override
                                    public void run() {
                                        copyPlainText(result);
                                    }
                                });
                        return true;
                    }
                });
    }

    private void toggleQuietMode() {
        WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(PageAssist.quietScript(), new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String result = decodeJsString(value);
                if (result != null && result.startsWith("on:")) {
                    int count = 0;
                    try {
                        count = Integer.parseInt(result.substring(3));
                    } catch (NumberFormatException ignored) {
                    }
                    KsToast.show(MainActivity.this,
                            getString(R.string.extra_quiet_on, count));
                } else if ("off".equals(result)) {
                    KsToast.show(MainActivity.this, R.string.extra_quiet_off);
                } else {
                    KsToast.show(MainActivity.this, R.string.extra_quiet_none);
                }
            }
        });
    }

    private void handleSelectionAction(String action, String text) {
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) {
            return;
        }
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null) {
            return;
        }
        String url = active.url == null ? "" : active.url;
        String title = TextUtils.isEmpty(active.title) ? url : active.title;
        String host = SiteSettingsStore.hostOf(url);
        if ("search".equals(action)) {
            tabManager.addTab(SearchEngine.buildUrl(this, clean), 0);
            syncActiveTab();
        } else if ("define".equals(action)) {
            tabManager.addTab(SearchEngine.buildUrl(this, "define " + clean), 0);
            syncActiveTab();
        } else if ("translate".equals(action)) {
            String target = "https://translate.google.com/?sl=auto&tl="
                    + Locale.getDefault().getLanguage() + "&text="
                    + Uri.encode(clean) + "&op=translate";
            tabManager.addTab(target, 0);
            syncActiveTab();
        } else if ("share".equals(action)) {
            shareText(clean);
        } else if ("markdown".equals(action)) {
            copyPlainText("> " + clean + "\n\n[" + title + "](" + url + ")");
        } else if ("convert".equals(action)) {
            showConvertDialog(clean);
        } else if ("note".equals(action)) {
            if (privateTabs.contains(active.id)) {
                KsToast.show(this, R.string.extra_note_in_private);
            } else {
                promptNoteForQuote(clean);
            }
        } else if ("highlight".equals(action)) {
            if (privateTabs.contains(active.id)) {
                KsToast.show(this, R.string.extra_note_in_private);
            } else {
                AdvancedStore.addNote(this, url, host, clean, "", true);
                refreshHighlights();
                KsToast.show(this, R.string.extra_note_saved);
            }
        }
    }

    private void copyPlainText(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(
                Context.CLIPBOARD_SERVICE);
        if (clipboard != null && text != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("KS Portal", text));
            KsToast.show(this, R.string.extra_copied);
        }
    }

    private String decodeJsString(String value) {
        if (value == null || "null".equals(value)) {
            return "";
        }
        try {
            JSONArray array = new JSONArray("[" + value + "]");
            return array.optString(0, "");
        } catch (JSONException exception) {
            return value;
        }
    }

    private void printPage() {
        WebView view = webView;
        if (view == null || isHomeUrl(view.getUrl())) {
            return;
        }
        PrintManager manager = (PrintManager) getSystemService(PRINT_SERVICE);
        if (manager == null) {
            KsToast.show(this, R.string.tool_unavailable);
            return;
        }
        String name = view.getTitle();
        if (TextUtils.isEmpty(name)) {
            name = view.getUrl();
        }
        PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(name);
        manager.print(name, adapter, null);
    }

    private void translatePage() {
        final WebView view = webView;
        if (view == null || TextUtils.isEmpty(view.getUrl()) || isHomeUrl(view.getUrl())
                || !view.getUrl().startsWith("http")) {
            return;
        }
        KsDialog.confirm(this, R.string.tool_translate,
                getString(R.string.translate_disclosure),
                R.string.dialog_cancel, R.string.translate_continue, false,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        chooseTranslateLanguage(view);
                    }
                }, null, null);
    }

    private void chooseTranslateLanguage(final WebView view) {
        final String[] codes = {"es", "fr", "de", "pt", "hi", "en", "it", "ja",
                "ko", "zh-CN", "ar", "ru"};
        final String[] names = {
                getString(R.string.language_spanish),
                getString(R.string.language_french),
                getString(R.string.language_german),
                getString(R.string.language_portuguese),
                getString(R.string.language_hindi),
                getString(R.string.language_english),
                getString(R.string.language_italian),
                getString(R.string.language_japanese),
                getString(R.string.language_korean),
                getString(R.string.language_chinese),
                getString(R.string.language_arabic),
                getString(R.string.language_russian)};
        KsDialog.choose(this, getString(R.string.translate_language), names,
                R.drawable.ic_globe, -1, new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int which) {
                        String target = codes[which];
                        String translated = "https://translate.google.com/translate"
                                + "?sl=auto&tl=" + Uri.encode(target)
                                + "&u=" + Uri.encode(view.getUrl());
                        BrowserTab active = tabManager.getActiveTab();
                        boolean privateTab = active != null
                                && tabManager.isPrivate(active.id);
                        if (privateTab) {
                            loadUrlWithSettings(view, translated);
                        } else {
                            int groupId = active == null ? 0 : active.groupId;
                            tabManager.addTab(translated, groupId);
                            syncActiveTab();
                        }
                        KsToast.show(MainActivity.this, R.string.translate_opened);
                    }
                });
    }

    private void toggleReaderMode() {
        if (webView == null || isHomeUrl(webView.getUrl())) {
            return;
        }
        String readerFont = PageAssist.readerFontCss(AdvancedStore.readerFont(this),
                AdvancedStore.readerDyslexic(this));
        String readerLine = AdvancedStore.readerLine(this);
        int readerWidth = AdvancedStore.readerWidth(this);
        String readerSpacing = AdvancedStore.readerDyslexic(this) ? "0.02em" : "normal";
        String script = "(function(){"
                + "if(window.__ksReader){window.__ksReader.remove();window.__ksReader=null;"
                + "return;}"
                + "var src=document.querySelector('article')||document.querySelector('main')"
                + "||document.body;if(!src){return;}"
                + "var wrap=document.createElement('div');wrap.id='ks-reader';"
                + "wrap.style.cssText='position:fixed;inset:0;z-index:2147483647;"
                + "background:#08090B;color:#F5F5F5;overflow:auto;padding:28px 22px 60px;"
                + "letter-spacing:" + readerSpacing + ";"
                + "font:18px/" + readerLine + " " + readerFont + ";';"
                + "var bar=document.createElement('div');"
                + "bar.style.cssText='display:flex;gap:10px;align-items:center;"
                + "justify-content:flex-end;margin-bottom:18px;';"
                + "var title=document.createElement('div');"
                + "title.textContent=document.title||'';"
                + "title.style.cssText='flex:1;font-size:13px;letter-spacing:.08em;"
                + "text-transform:uppercase;color:#A1A1AA;overflow:hidden;"
                + "text-overflow:ellipsis;white-space:nowrap;';"
                + "bar.appendChild(title);"
                + "function btn(t,fn){var b=document.createElement('button');b.textContent=t;"
                + "b.style.cssText='background:#191B20;color:#F5F5F5;border:1px solid #292B30;"
                + "border-radius:10px;padding:8px 12px;font-size:14px;';"
                + "b.onclick=fn;bar.appendChild(b);return b;}"
                + "btn('A-',function(){var n=parseInt(wrap.dataset.size||'18',10);"
                + "n=Math.max(14,n-2);wrap.dataset.size=n;wrap.style.fontSize=n+'px';});"
                + "btn('A+',function(){var n=parseInt(wrap.dataset.size||'18',10);"
                + "n=Math.min(30,n+2);wrap.dataset.size=n;wrap.style.fontSize=n+'px';});"
                + "btn('Light',function(){var dark=wrap.dataset.light!=='1';"
                + "wrap.dataset.light=dark?'1':'0';wrap.style.background=dark?'#F5F5F5':'#08090B';"
                + "wrap.style.color=dark?'#08090B':'#F5F5F5';});"
                + "btn('Close',function(){wrap.remove();window.__ksReader=null;});"
                + "var body=document.createElement('div');body.style.maxWidth='" + readerWidth + "px';"
                + "body.style.margin='0 auto';"
                + "var clone=src.cloneNode(true);"
                + "clone.querySelectorAll('script,style,nav,aside,form,iframe,video,audio,"
                + "button,input,select,textarea,header,footer').forEach(function(n){n.remove();});"
                + "body.innerHTML=clone.innerHTML;"
                + "body.querySelectorAll('a').forEach(function(a){a.target='_blank';});"
                + "wrap.appendChild(bar);wrap.appendChild(body);"
                + "document.documentElement.appendChild(wrap);window.__ksReader=wrap;})();";
        webView.evaluateJavascript(script, null);
    }

    private void savePageOffline() {
        if (webView == null || isHomeUrl(webView.getUrl())) {
            return;
        }
        String script = "(function(){try{"
                + "var html='<!doctype html>'+document.documentElement.outerHTML;"
                + "KSPortalWeb.savePage(html,document.title||location.hostname||'page');"
                + "}catch(e){}})();";
        webView.evaluateJavascript(script, null);
    }

    private void chooseTextSize() {
        final int[] values = {85, 100, 115, 130, 150};
        int[] labels = {R.string.text_size_small, R.string.text_size_default,
                R.string.text_size_large, R.string.text_size_larger,
                R.string.text_size_largest};
        int checked = 1;
        int current = settingsPrefs.getInt("appearance_text_zoom", 100);
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], R.drawable.ic_screen_size, true)
                    .checked(i == checked);
        }
        KsDialog.menu(this, R.string.tool_text_size, values, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        settingsPrefs.edit().putInt("appearance_text_zoom",
                                values[index]).apply();
                        applyWebSettingsToAll();
                    }
                });
    }

    private void chooseDarkMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            KsToast.show(this, R.string.tool_dark_unsupported);
            return;
        }
        final int[] values = {-1, 0, 1};
        int[] labels = {R.string.dark_mode_auto, R.string.dark_mode_off,
                R.string.dark_mode_on};
        int current = settingsPrefs.getInt("appearance_force_dark", -1);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], R.drawable.ic_settings, true)
                    .checked(i == checked);
        }
        KsDialog.menu(this, R.string.tool_dark_mode, values, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        settingsPrefs.edit().putInt("appearance_force_dark",
                                values[index]).apply();
                        applyWebSettingsToAll();
                    }
                });
    }

    private void applyWebSettingsToAll() {
        for (WebView tabView : tabViews.values()) {
            applyWebSettings(tabView.getSettings());
        }
    }

    private void startVoiceSearch() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt));
        try {
            startActivityForResult(intent, REQUEST_VOICE_SEARCH);
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.voice_unavailable);
        }
    }

    private void startPortalVoiceSearch() {
        if (isFinishing()) {
            return;
        }
        voiceSearchPendingPermission = false;
        stopPortalSpeechRecognizer(true);
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            notifyPortalVoiceError("unavailable");
            KsToast.show(this, R.string.voice_unavailable);
            return;
        }
        if (!hasRuntimePermission(Manifest.permission.RECORD_AUDIO)) {
            voiceSearchPendingPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_VOICE_PERMISSION);
            return;
        }
        startPortalSpeechRecognizer();
    }

    private void startPortalSpeechRecognizer() {
        if (isFinishing()) {
            return;
        }
        if (!hasRuntimePermission(Manifest.permission.RECORD_AUDIO)) {
            notifyPortalVoiceError("permission");
            KsToast.show(this, R.string.voice_permission_needed, Toast.LENGTH_LONG);
            return;
        }
        stopPortalSpeechRecognizer(false);
        final int session = ++voiceSession;
        final SpeechRecognizer recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer = recognizer;
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (session != voiceSession) {
                    return;
                }
                notifyPortalVoiceState("listening");
            }

            @Override
            public void onBeginningOfSpeech() {
                if (session != voiceSession) {
                    return;
                }
                notifyPortalVoiceState("speaking");
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (session != voiceSession) {
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (now - voiceLevelSentAt < 70L) {
                    return;
                }
                voiceLevelSentAt = now;
                float level = (rmsdB + 2f) / 12f;
                if (level < 0f) {
                    level = 0f;
                } else if (level > 1f) {
                    level = 1f;
                }
                notifyPortalVoiceLevel(level);
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
                if (session != voiceSession) {
                    return;
                }
                notifyPortalVoiceState("processing");
            }

            @Override
            public void onError(int error) {
                if (session != voiceSession) {
                    return;
                }
                stopPortalSpeechRecognizer(false);
                String code = voiceErrorCode(error);
                notifyPortalVoiceError(code);
                showVoiceErrorToast(code);
            }

            @Override
            public void onResults(Bundle results) {
                if (session != voiceSession) {
                    return;
                }
                String text = firstVoiceResult(results);
                stopPortalSpeechRecognizer(false);
                if (TextUtils.isEmpty(text)) {
                    notifyPortalVoiceError("no_match");
                    KsToast.show(MainActivity.this, R.string.voice_no_match,
                            Toast.LENGTH_LONG);
                    return;
                }
                String target = resolveUserInput(text);
                if (target == null) {
                    notifyPortalVoiceError("no_match");
                    KsToast.show(MainActivity.this, R.string.voice_no_match,
                            Toast.LENGTH_LONG);
                    return;
                }
                notifyPortalVoiceState("done");
                openUrlInActiveTab(target);
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (session != voiceSession) {
                    return;
                }
                String text = firstVoiceResult(partialResults);
                if (!TextUtils.isEmpty(text)) {
                    notifyPortalVoicePartial(text);
                }
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                Locale.getDefault().toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            recognizer.startListening(intent);
        } catch (SecurityException exception) {
            stopPortalSpeechRecognizer(false);
            notifyPortalVoiceError("permission");
            KsToast.show(this, R.string.voice_permission_needed, Toast.LENGTH_LONG);
        } catch (RuntimeException exception) {
            stopPortalSpeechRecognizer(false);
            notifyPortalVoiceError("error");
            KsToast.show(this, R.string.voice_error, Toast.LENGTH_LONG);
        }
    }

    private void stopPortalSpeechRecognizer(boolean cancel) {
        voiceSession++;
        SpeechRecognizer recognizer = speechRecognizer;
        speechRecognizer = null;
        if (recognizer == null) {
            return;
        }
        if (cancel) {
            try {
                recognizer.cancel();
            } catch (RuntimeException ignored) {
            }
        }
        try {
            recognizer.destroy();
        } catch (RuntimeException ignored) {
        }
    }

    private static String voiceErrorCode(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "permission";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "network";
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "no_match";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "busy";
            case SpeechRecognizer.ERROR_AUDIO:
                return "audio";
            default:
                return "error";
        }
    }

    private void showVoiceErrorToast(String code) {
        int message;
        if ("permission".equals(code)) {
            message = R.string.voice_permission_needed;
        } else if ("network".equals(code)) {
            message = R.string.voice_network_error;
        } else if ("no_match".equals(code)) {
            message = R.string.voice_no_match;
        } else if ("busy".equals(code)) {
            message = R.string.voice_busy;
        } else if ("unavailable".equals(code)) {
            message = R.string.voice_unavailable;
        } else {
            message = R.string.voice_error;
        }
        KsToast.show(this, message, Toast.LENGTH_LONG);
    }

    private static String firstVoiceResult(Bundle bundle) {
        if (bundle == null) {
            return "";
        }
        ArrayList<String> results = bundle.getStringArrayList(
                SpeechRecognizer.RESULTS_RECOGNITION);
        if (results == null) {
            return "";
        }
        for (int i = 0; i < results.size(); i++) {
            String value = results.get(i);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private void evaluatePortalVoiceScript(final String script) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    evaluatePortalVoiceScript(script);
                }
            });
            return;
        }
        WebView view = webView;
        if (view == null) {
            return;
        }
        if (!isHomeUrl(currentUrl) && !isHomeUrl(view.getUrl())) {
            return;
        }
        view.evaluateJavascript(script, null);
    }

    private void notifyPortalVoiceState(String state) {
        evaluatePortalVoiceScript("(function(){try{if(typeof window.KSPortalVoiceState"
                + "==='function'){window.KSPortalVoiceState("
                + JSONObject.quote(state) + ");}}catch(e){}})();");
    }

    private void notifyPortalVoiceLevel(float level) {
        evaluatePortalVoiceScript("(function(){try{if(typeof window.KSPortalVoiceLevel"
                + "==='function'){window.KSPortalVoiceLevel("
                + String.format(Locale.US, "%.3f", level)
                + ");}}catch(e){}})();");
    }

    private void notifyPortalVoicePartial(String text) {
        evaluatePortalVoiceScript("(function(){try{if(typeof window.KSPortalVoicePartial"
                + "==='function'){window.KSPortalVoicePartial("
                + JSONObject.quote(text) + ");}}catch(e){}})();");
    }

    private void notifyPortalVoiceError(String code) {
        evaluatePortalVoiceScript("(function(){try{if(typeof window.KSPortalVoiceError"
                + "==='function'){window.KSPortalVoiceError("
                + JSONObject.quote(code) + ");}}catch(e){}})();");
    }

    private void openCurrentInPrivateTab() {
        if (webView == null || TextUtils.isEmpty(webView.getUrl())
                || isHomeUrl(webView.getUrl())) {
            return;
        }
        openUrlInPrivateTab(webView.getUrl(), activeGroupId());
        KsToast.show(this, R.string.tool_private_tab_opened);
    }

    private int activeGroupId() {
        BrowserTab active = tabManager.getActiveTab();
        return active == null ? 0 : active.groupId;
    }

    private void openUrlInPrivateTab(final String url, final int groupId) {
        runWithPrivateUnlock(new Runnable() {
            @Override
            public void run() {
                BrowserTab tab = tabManager.addTab(url, groupId);
                privateTabs.add(tab.id);
                tabManager.setPrivate(tab.id, true);
                privateTabHosts.put(tab.id, new ArrayList<String>());
                syncActiveTab();
            }
        });
    }

    private void runWithPrivateUnlock(final Runnable action) {
        if (!AdvancedStore.isPrivateLock(this) || privateUnlocked) {
            action.run();
            return;
        }
        pendingPrivateAction = action;
        if (!privatePromptShowing) {
            privatePromptShowing = true;
            if (!AppLock.request(this, REQUEST_PRIVATE_UNLOCK)) {
                privatePromptShowing = false;
                pendingPrivateAction = null;
            }
        }
    }

    private void maybePromptPrivateLock() {
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active == null || !privateTabs.contains(active.id)
                || !AdvancedStore.isPrivateLock(this) || privateUnlocked
                || privatePromptShowing) {
            return;
        }
        privatePromptShowing = true;
        if (!AppLock.request(this, REQUEST_PRIVATE_UNLOCK)) {
            privatePromptShowing = false;
            leavePrivateTab();
        }
    }

    private void leavePrivateTab() {
        for (BrowserTab tab : tabManager.getTabs()) {
            if (!privateTabs.contains(tab.id)) {
                tabManager.selectTab(tab.id);
                return;
            }
        }
        tabManager.addTab(newTabUrl(), 0);
        syncActiveTab();
    }

    private void maybePromptAppLock() {
        if (!AdvancedStore.isAppLock(this) || appUnlocked) {
            return;
        }
        if (!AppLock.request(this, REQUEST_APP_UNLOCK)) {
            appUnlocked = true;
        }
    }

    private void applyScreenSecurity() {
        boolean secure = false;
        BrowserTab active = tabManager == null ? null : tabManager.getActiveTab();
        if (active != null && privateTabs.contains(active.id)) {
            secure = true;
        }
        if (secure) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    private void addToHomeScreen() {
        if (webView == null || TextUtils.isEmpty(webView.getUrl())
                || isHomeUrl(webView.getUrl())) {
            return;
        }
        BrowserTab active = tabManager.getActiveTab();
        if (active != null && privateTabs.contains(active.id)) {
            KsToast.show(this, R.string.private_download_blocked);
            return;
        }
        try {
            Intent shortcut = new Intent(Intent.ACTION_VIEW, Uri.parse(webView.getUrl()));
            shortcut.setClass(this, MainActivity.class);
            shortcut.putExtra(EXTRA_OPEN_URL, webView.getUrl());
            String title = TextUtils.isEmpty(webView.getTitle())
                    ? webView.getUrl() : webView.getTitle();
            String host = SiteSettingsStore.hostOf(webView.getUrl());
            Bitmap icon = active == null || active.favicon == null
                    || !host.equals(active.faviconHost) ? null
                    : Bitmap.createScaledBitmap(active.favicon, 96, 96, true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ShortcutManager manager = getSystemService(ShortcutManager.class);
                if (manager == null || !manager.isRequestPinShortcutSupported()) {
                    KsToast.show(this, R.string.tool_unavailable);
                    return;
                }
                Icon shortcutIcon = icon == null
                        ? Icon.createWithResource(this, R.mipmap.ic_launcher)
                        : Icon.createWithBitmap(icon);
                ShortcutInfo info = new ShortcutInfo.Builder(this,
                        "page_" + Math.abs(webView.getUrl().hashCode()))
                        .setShortLabel(title)
                        .setIcon(shortcutIcon)
                        .setIntent(shortcut)
                        .build();
                manager.requestPinShortcut(info, null);
            } else {
                Intent install = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
                install.putExtra(Intent.EXTRA_SHORTCUT_INTENT, shortcut);
                install.putExtra(Intent.EXTRA_SHORTCUT_NAME, title);
                if (icon != null) {
                    install.putExtra(Intent.EXTRA_SHORTCUT_ICON, icon);
                } else {
                    install.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                            Intent.ShortcutIconResource.fromContext(this,
                                    R.mipmap.ic_launcher));
                }
                sendBroadcast(install);
            }
            KsToast.show(this, R.string.tool_add_home_done);
        } catch (Exception exception) {
            KsToast.show(this, R.string.tool_unavailable);
        }
    }

    private void toggleAutoplay() {
        boolean enabled = !settingsPrefs.getBoolean("media_autoplay", false);
        settingsPrefs.edit().putBoolean("media_autoplay", enabled).apply();
        applyWebSettingsToAll();
        KsToast.show(this, enabled ? R.string.autoplay_enabled
                : R.string.autoplay_disabled);
    }

    private void showMenu(View anchor) {
        hideKeyboard();
        urlBar.clearFocus();
        final String menuUrl = webView == null ? currentUrl : webView.getUrl();
        final boolean home = isHomeUrl(menuUrl);
        final String desktopHost = SiteSettingsStore.hostOf(menuUrl);
        final boolean desktopSite = SiteSettingsStore.SCREEN_DESKTOP.equals(
                SiteSettingsStore.getScreenSizeId(this, desktopHost));
        final boolean bookmarked = BookmarkRepository.contains(this, menuUrl);
        final boolean canGoBack = webView != null && webView.canGoBack();
        final boolean canGoForward = webView != null && webView.canGoForward();

        java.util.List<Integer> idList = new java.util.ArrayList<Integer>();
        java.util.List<KsDialog.MenuAction> actionList =
                new java.util.ArrayList<KsDialog.MenuAction>();
        idList.add(Integer.valueOf(9));
        actionList.add(new KsDialog.MenuAction(R.string.action_reload,
                R.drawable.ic_menu_reload, true).iconOnly());
        idList.add(Integer.valueOf(13));
        actionList.add(new KsDialog.MenuAction(R.string.back,
                R.drawable.ic_arrow_back, canGoBack).iconOnly().connected());
        idList.add(Integer.valueOf(12));
        actionList.add(new KsDialog.MenuAction(R.string.home_description,
                R.drawable.ic_home, true).iconOnly().connected());
        idList.add(Integer.valueOf(14));
        actionList.add(new KsDialog.MenuAction(R.string.forward,
                R.drawable.ic_arrow_forward, canGoForward).iconOnly().connected());
        idList.add(Integer.valueOf(11));
        actionList.add(new KsDialog.MenuAction(R.string.settings_title,
                R.drawable.ic_settings, true).iconOnly());
        idList.add(Integer.valueOf(2));
        actionList.add(new KsDialog.MenuAction(
                bookmarked ? R.string.bookmark_remove : R.string.bookmark_add,
                R.drawable.ic_bookmark, true).rowHeight(35).fillWidth());
        idList.add(Integer.valueOf(1));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_new_tab,
                R.drawable.ic_add, true).iconOnly());
        idList.add(Integer.valueOf(3));
        actionList.add(new KsDialog.MenuAction(R.string.history_title,
                R.drawable.ic_history, true).iconOnly());
        idList.add(Integer.valueOf(4));
        actionList.add(new KsDialog.MenuAction(R.string.find_in_page,
                R.drawable.ic_search, true).iconOnly());
        if (!home) {
            idList.add(Integer.valueOf(5));
            actionList.add(new KsDialog.MenuAction(
                    desktopSite ? R.string.mobile_site : R.string.desktop_site,
                    R.drawable.ic_screen_size, true).rowHeight(35).fillWidth());
        }
        idList.add(Integer.valueOf(6));
        actionList.add(new KsDialog.MenuAction(R.string.tools_title,
                R.drawable.ic_menu_open, true).rowHeight(35).fillWidth());
        idList.add(Integer.valueOf(7));
        actionList.add(new KsDialog.MenuAction(R.string.downloads_action,
                R.drawable.ic_file_download, true).iconOnly());
        idList.add(Integer.valueOf(8));
        actionList.add(new KsDialog.MenuAction(R.string.action_share,
                R.drawable.ic_menu_share, true).iconOnly());
        idList.add(Integer.valueOf(10));
        actionList.add(new KsDialog.MenuAction(R.string.action_open,
                R.drawable.ic_menu_open, true).rowHeight(35).fillWidth());

        final int[] ids = new int[idList.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = idList.get(i).intValue();
        }
        KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);

        KsDialog.menu(this, 0, ids, actions, new KsDialog.ChoiceAction() {
            @Override
            public void run(int index) {
                switch (ids[index]) {
                    case 1:
                        tabManager.addTab(newTabUrl(), 0);
                        break;
                    case 2:
                        toggleBookmark();
                        break;
                    case 3:
                        openHistoryPage();
                        break;
                    case 4:
                        showFindBar();
                        break;
                    case 5:
                        SiteSettingsStore.setScreenSizeId(MainActivity.this, desktopHost,
                                desktopSite ? SiteSettingsStore.SCREEN_DEFAULT
                                        : SiteSettingsStore.SCREEN_DESKTOP);
                        reloadActiveTabWithSiteSettings();
                        break;
                    case 6:
                        showToolsMenu();
                        break;
                    case 7:
                        openDownloadsPage();
                        break;
                    case 8:
                        shareUrl();
                        break;
                    case 9:
                        if (webView != null) {
                            reloadPage(webView);
                        }
                        break;
                    case 10:
                        openInBrowser();
                        break;
                    case 11:
                        openSettingsPage();
                        break;
                    case 12:
                        goHome();
                        break;
                    case 13:
                        if (webView != null && webView.canGoBack()) {
                            webView.goBack();
                        }
                        break;
                    case 14:
                        if (webView != null && webView.canGoForward()) {
                            webView.goForward();
                        }
                        break;
                    default:
                        break;
                }
            }
        }, false, null, null, true);
    }

    private void showSiteMenu(View anchor) {
        hideKeyboard();
        urlBar.clearFocus();
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        String url = webView != null && !TextUtils.isEmpty(webView.getUrl())
                ? webView.getUrl() : currentUrl;
        if (TextUtils.isEmpty(url) || isHomeUrl(url)) {
            return;
        }
        final String siteUrl = url;
        final String host = SiteSettingsStore.hostOf(siteUrl);
        String title = tab == null ? "" : tab.title;
        if (TextUtils.isEmpty(title)) {
            title = host;
        }
        final String siteTitle = title;

        final boolean adBlockEnabled = SiteSettingsStore.getBoolean(this, host,
                SiteSettingsStore.KEY_ADBLOCK, AdBlocker.isEnabled(this));
        View header = getLayoutInflater().inflate(R.layout.item_site_menu_header, null, false);
        ImageView icon = header.findViewById(R.id.siteMenuIcon);
        if (siteLogo != null && siteLogo.getDrawable() != null) {
            if (icon instanceof OctagonIconView) {
                ((OctagonIconView) icon).setArtwork(true);
            }
            icon.setImageDrawable(siteLogo.getDrawable());
        }
        ((TextView) header.findViewById(R.id.siteMenuTitle)).setText(siteTitle);
        ((TextView) header.findViewById(R.id.siteMenuHost)).setText(host);
        ((TextView) header.findViewById(R.id.siteMenuUrl)).setText(siteUrl);

        View body = buildSiteMenuBody(siteUrl);

        final int[] ids = {1, 2, 3, 4};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[]{
                new KsDialog.MenuAction(R.string.site_settings,
                        R.drawable.ic_settings, true),
                new KsDialog.MenuAction(R.string.adblocking,
                        R.drawable.ic_adblock, true).checked(adBlockEnabled),
                new KsDialog.MenuAction(getString(R.string.label_with_value,
                        getString(R.string.site_menu_screen_size),
                        SiteSettingsStore.screenSizeLabel(this, host)),
                        R.drawable.ic_screen_size, true).submenu(),
                new KsDialog.MenuAction(getString(R.string.label_with_value,
                        getString(R.string.site_menu_cookies),
                        SiteCookies.summary(this, siteUrl)),
                        R.drawable.ic_cookie, true).submenu()
        };
        KsDialog.menu(this, 0, ids, actions, new KsDialog.ChoiceAction() {
            @Override
            public void run(int index) {
                switch (ids[index]) {
                    case 1:
                        Intent intent = new Intent(MainActivity.this,
                                SiteSettingsActivity.class);
                        intent.putExtra(SiteSettingsActivity.EXTRA_SITE_URL, siteUrl);
                        intent.putExtra(SiteSettingsActivity.EXTRA_SITE_TITLE, siteTitle);
                        startActivityForResult(intent, REQUEST_SITE_SETTINGS);
                        break;
                    case 2:
                        SiteSettingsStore.setBoolean(MainActivity.this, host,
                                SiteSettingsStore.KEY_ADBLOCK, !adBlockEnabled);
                        reloadActiveTabWithSiteSettings();
                        break;
                    case 3:
                        ScreenSizeDialog.show(MainActivity.this, siteUrl,
                                new ScreenSizeDialog.Listener() {
                                    @Override
                                    public void onScreenSizeChanged() {
                                        reloadActiveTabWithSiteSettings();
                                    }
                                });
                        break;
                    case 4:
                        CookieDialog.show(MainActivity.this, siteUrl);
                        break;
                    default:
                        break;
                }
            }
        }, false, header, body);
    }

    private View buildSiteMenuBody(String siteUrl) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        addSiteInfoRow(container, R.string.site_info_cookies,
                SiteCookies.summary(this, siteUrl), 0);
        return container;
    }

    private void addSiteInfoRow(LinearLayout container, int labelRes,
                                String value, int colorRes) {
        View row = getLayoutInflater().inflate(R.layout.item_ks_info_row,
                container, false);
        ((TextView) row.findViewById(R.id.ksInfoLabel)).setText(labelRes);
        TextView valueView = row.findViewById(R.id.ksInfoValue);
        valueView.setText(value);
        if (colorRes != 0) {
            valueView.setTextColor(getResources().getColor(colorRes));
        }
        container.addView(row);
    }

    private void reloadActiveTabWithSiteSettings() {
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        if (tab == null) {
            return;
        }
        WebView view = tabViews.get(tab.id);
        if (view == null) {
            return;
        }
        String url = view.getUrl();
        if (TextUtils.isEmpty(url)) {
            url = tab.url;
        }
        applySiteSettings(view, url);
        reloadPage(view);
    }

    private void reloadPage(final WebView view) {
        if (view == null) {
            return;
        }
        cacheBypassReloads.add(view);
        view.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
        view.reload();
        view.postDelayed(new Runnable() {
            @Override
            public void run() {
                restoreCacheMode(view);
            }
        }, 30000);
    }

    private void restoreCacheMode(WebView view) {
        if (view != null && cacheBypassReloads.remove(view)) {
            view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        }
    }

    private boolean saveDataUrl(String dataUrl, String name, String mimeType) {
        if (TextUtils.isEmpty(dataUrl) || !dataUrl.startsWith("data:")) {
            return false;
        }
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || comma == dataUrl.length() - 1) {
            KsToast.show(this, R.string.download_start_failed);
            return false;
        }
        String meta = dataUrl.substring(5, comma);
        String payload = dataUrl.substring(comma + 1);
        byte[] bytes;
        try {
            if (meta.toLowerCase(java.util.Locale.US).contains(";base64")) {
                bytes = Base64.decode(payload, Base64.DEFAULT);
            } else {
                bytes = java.net.URLDecoder.decode(payload, "UTF-8")
                        .getBytes(java.nio.charset.Charset.forName("UTF-8"));
            }
        } catch (Exception exception) {
            KsToast.show(this, R.string.download_start_failed);
            return false;
        }
        String resolvedMime = TextUtils.isEmpty(mimeType)
                ? meta.split(";")[0] : mimeType;
        String resolvedName = name;
        if (TextUtils.isEmpty(resolvedName)) {
            resolvedName = resolvedMime.startsWith("image/") ? "image" : "download";
            String extension = android.webkit.MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(resolvedMime);
            if (!TextUtils.isEmpty(extension)) {
                resolvedName = resolvedName + "." + extension;
            }
        }
        DownloadRepository repository = DownloadRepository.getInstance(this);
        DownloadItem item = repository.saveBytes(bytes, resolvedName, resolvedMime,
                currentUrl);
        if (item == null || item.status == DownloadItem.STATUS_FAILED) {
            KsToast.show(this, R.string.download_start_failed);
            return false;
        }
        KsToast.show(this, getString(R.string.download_started, item.fileName));
        return true;
    }

    private void fetchBlobDownload(final WebView view, final String url,
                                   final String contentDisposition, final String mimeType) {
        final String name = DownloadRepository.getInstance(this)
                .suggestFileName(url, contentDisposition, mimeType);
        String script = "(function(){fetch(" + JSONObject.quote(url) + ")"
                + ".then(function(r){return r.blob();})"
                + ".then(function(b){var reader=new FileReader();"
                + "reader.onload=function(){KSPortalNative.saveBlob(reader.result,"
                + JSONObject.quote(name) + ",b.type||" + JSONObject.quote(mimeType) + ");};"
                + "reader.readAsDataURL(b);})"
                + ".catch(function(){});})();";
        view.evaluateJavascript(script, null);
    }

    private String certificateName(SslCertificate.DName name) {
        if (name == null) {
            return "";
        }
        String common = name.getCName();
        String organization = name.getOName();
        if (!TextUtils.isEmpty(common)) {
            return common;
        }
        return TextUtils.isEmpty(organization) ? "" : organization;
    }

    private String sslErrorText(int error) {
        switch (error) {
            case SslError.SSL_EXPIRED:
                return getString(R.string.ssl_error_expired);
            case SslError.SSL_IDMISMATCH:
                return getString(R.string.ssl_error_mismatch);
            case SslError.SSL_UNTRUSTED:
                return getString(R.string.ssl_error_untrusted);
            case SslError.SSL_NOTYETVALID:
                return getString(R.string.ssl_error_not_yet_valid);
            case SslError.SSL_DATE_INVALID:
                return getString(R.string.ssl_error_date);
            case SslError.SSL_INVALID:
            default:
                return getString(R.string.ssl_error_invalid);
        }
    }

    private void showLinkContextMenu(final WebView view, final String url,
                                     final boolean imageLink) {
        String imageUrl = null;
        if (imageLink) {
            WebView.HitTestResult hit = view.getHitTestResult();
            imageUrl = hit == null ? null : hit.getExtra();
        }
        final String targetImage = imageUrl;
        String[] items = targetImage == null
                ? new String[]{getString(R.string.context_open_new_tab),
                getString(R.string.context_open_private),
                getString(R.string.context_copy_link),
                getString(R.string.context_share_link),
                getString(R.string.context_download_link)}
                : new String[]{getString(R.string.context_open_new_tab),
                getString(R.string.context_open_private),
                getString(R.string.context_copy_link),
                getString(R.string.context_share_link),
                getString(R.string.context_save_image)};
        int[] icons = {R.drawable.ic_menu_open, R.drawable.ic_shield,
                R.drawable.ic_menu_copy, R.drawable.ic_menu_share,
                targetImage == null ? R.drawable.ic_file_download : R.drawable.ic_image};
        KsDialog.choose(this, url, items, icons, -1, new KsDialog.ChoiceAction() {
            @Override
            public void run(int which) {
                if (which == 0) {
                    tabManager.addTab(url, 0);
                    syncActiveTab();
                } else if (which == 1) {
                    openUrlInPrivateTab(url, 0);
                } else if (which == 2) {
                    copyText(url);
                } else if (which == 3) {
                    shareText(url);
                } else if (targetImage != null) {
                    saveImage(targetImage);
                } else {
                    startDownloadOrConfirm(url, defaultUserAgent, null, null,
                            -1, view.getUrl());
                }
            }
        });
    }

    private void showImageContextMenu(final WebView view, final String url) {
        String[] items = new String[]{getString(R.string.context_open_image),
                getString(R.string.context_open_private),
                getString(R.string.context_save_image),
                getString(R.string.context_copy_image),
                getString(R.string.context_share_image)};
        int[] icons = {R.drawable.ic_menu_open, R.drawable.ic_shield,
                R.drawable.ic_file_download, R.drawable.ic_menu_copy,
                R.drawable.ic_menu_share};
        KsDialog.choose(this, url, items, icons, -1, new KsDialog.ChoiceAction() {
            @Override
            public void run(int which) {
                if (which == 0) {
                    tabManager.addTab(url, 0);
                    syncActiveTab();
                } else if (which == 1) {
                    openUrlInPrivateTab(url, 0);
                } else if (which == 2) {
                    saveImage(url);
                } else if (which == 3) {
                    copyText(url);
                } else {
                    shareText(url);
                }
            }
        });
    }

    private void saveImage(String url) {
        String userAgent = defaultUserAgent != null ? defaultUserAgent
                : webView == null ? "" : webView.getSettings().getUserAgentString();
        startDownloadOrConfirm(url, userAgent, null, "image/*", -1,
                webView == null ? null : webView.getUrl());
    }

    private void copyText(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("URL", text));
            KsToast.show(this, R.string.url_copied);
        }
    }

    private void shareText(String text) {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(share, getString(R.string.share_chooser)));
        } catch (Exception exception) {
            copyPlainText(text);
        }
    }

    private void toggleBookmark() {
        String url = webView == null ? currentUrl : webView.getUrl();
        if (TextUtils.isEmpty(url) || isHomeUrl(url)) {
            return;
        }
        if (BookmarkRepository.contains(this, url)) {
            if (BookmarkRepository.remove(this, url)) {
                KsToast.show(this, R.string.bookmark_removed);
            }
            return;
        }
        BrowserTab tab = tabManager == null ? null : tabManager.getActiveTab();
        String title = tab == null ? null : tab.title;
        int result = BookmarkRepository.add(this, title, url);
        int message = result == BookmarkRepository.ADDED
                ? R.string.tabs_bookmark_added
                : result == BookmarkRepository.EXISTS
                ? R.string.tabs_bookmark_exists : R.string.tabs_bookmark_failed;
        KsToast.show(this, message);
    }

    private void openDownloadsPage() {
        startActivity(new Intent(this, DownloadsActivity.class));
    }

    private void scanPageMedia(final WebView view, final int tabId, final String pageUrl,
                               final String pageTitle) {
        if (view == null || tabId < 0 || privateTabs.contains(tabId)
                || TextUtils.isEmpty(pageUrl) || isHomeUrl(pageUrl)) {
            return;
        }
        String script = "(function(){try{var out=[];"
                + "function abs(u){if(!u)return '';try{return new URL(u,location.href).href;}"
                + "catch(e){return '';}}"
                + "function isMedia(u){u=(u||'').split('#')[0].split('?')[0].toLowerCase();"
                + "return /\\/videoplayback/.test(u)||"
                + "/\\.(mp4|m4v|webm|mov|mkv|flv|avi|ogv|3gp|m3u8|mpd|mp3|m4a|aac|ogg|opus|wav|flac)$/.test(u);}"
                + "function push(u,m,l,w,h,d){u=abs(u);if(!u||u.indexOf('http')!==0)return;"
                + "if(!isMedia(u)&&!/^(video|audio)\\//i.test(String(m||'')))return;"
                + "out.push({u:u,m:String(m||''),l:String(l||''),w:w|0,h:h|0,d:d|0});}"
                + "var media=document.querySelectorAll('video,audio');"
                + "for(var i=0;i<media.length;i++){var v=media[i];"
                + "var rel=v.getAttribute('title')||v.getAttribute('aria-label')"
                + "||v.getAttribute('data-title')||'';"
                + "push(v.currentSrc||v.src||'',v.type||'',rel,v.videoWidth||0,"
                + "v.videoHeight||0,(v.duration||0)*1000);"
                + "var sources=v.querySelectorAll('source');"
                + "for(var j=0;j<sources.length;j++){push(sources[j].src||'',"
                + "sources[j].type||'',rel,v.videoWidth||0,v.videoHeight||0,"
                + "(v.duration||0)*1000);}}"
                + "var links=document.querySelectorAll('a[href]');"
                + "for(var k=0;k<links.length;k++){var a=links[k];var href=a.href||'';"
                + "if(isMedia(href))push(href,'',(a.textContent||'').trim(),0,0,0);}"
                + "var metas=document.querySelectorAll('meta[property],meta[name]');"
                + "for(var n=0;n<metas.length;n++){var meta=metas[n];"
                + "var p=(meta.getAttribute('property')||meta.getAttribute('name')"
                + "||'').toLowerCase();"
                + "if(p==='og:video'||p==='og:video:url'||p==='og:video:secure_url'"
                + "||p==='og:audio'||p==='og:audio:url'||p==='twitter:player:stream')"
                + "{push(meta.content||'','','',0,0,0);}}"
                + "try{var entries=performance.getEntriesByType('resource');"
                + "for(var r=0;r<entries.length;r++){push(entries[r].name||'','','',0,0,0);}}"
                + "catch(e){}"
                + "try{var data=document.querySelectorAll('script[type=\"application/ld+json\"]');"
                + "for(var s=0;s<data.length;s++){try{var obj=JSON.parse("
                + "data[s].textContent||'{}');var list=Array.isArray(obj)?obj:[obj];"
                + "for(var q=0;q<list.length;q++){var item=list[q]||{};"
                + "if(item.contentUrl)push(item.contentUrl,'','',0,0,0);"
                + "if(item.video&&item.video.contentUrl)push(item.video.contentUrl,"
                + "'','',0,0,0);}}catch(e){}}}catch(e){}"
                + "return out;}catch(e){return [];}})()";
        view.evaluateJavascript(script, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (TextUtils.isEmpty(value) || "null".equals(value)) {
                    return;
                }
                try {
                    VideoSniffer.ingestDom(tabId, new JSONArray(value), pageUrl,
                            pageTitle);
                } catch (JSONException ignored) {
                }
                if (tabManager != null && tabManager.getActiveTabId() == tabId) {
                    updateMediaButton();
                }
            }
        });
    }

    private void injectMediaWatcher(WebView view) {
        if (view == null) {
            return;
        }
        String script = "(function(){if(window.__ksMediaWatch){return;}window.__ksMediaWatch=1;"
                + "function abs(u){if(!u)return '';try{return new URL(u,location.href).href;}"
                + "catch(e){return '';}}"
                + "function collect(){try{var now=Date.now();"
                + "if(now-(window.__ksMediaLast||0)<800){return;}"
                + "window.__ksMediaLast=now;var out=[];"
                + "var media=document.querySelectorAll('video,audio');"
                + "for(var i=0;i<media.length;i++){var v=media[i];"
                + "var src=v.currentSrc||v.src||'';"
                + "if(!src||src.indexOf('blob:')===0||src.indexOf('data:')===0){continue;}"
                + "var rel=v.getAttribute('title')||v.getAttribute('aria-label')"
                + "||v.getAttribute('data-title')||'';"
                + "out.push({u:abs(src),m:v.type||'',l:rel,w:v.videoWidth||0,"
                + "h:v.videoHeight||0,d:(v.duration||0)*1000});"
                + "var sources=v.querySelectorAll('source');"
                + "for(var j=0;j<sources.length;j++){var s=sources[j].src||'';"
                + "if(!s||s.indexOf('blob:')===0||s.indexOf('data:')===0){continue;}"
                + "out.push({u:abs(s),m:sources[j].type||'',l:rel,w:0,h:0,d:0});}}"
                + "if(out.length){try{KSPortalWeb.reportMedia(JSON.stringify(out));}"
                + "catch(e){}}}catch(e){}}"
                + "function later(){setTimeout(collect,250);}"
                + "document.addEventListener('play',later,true);"
                + "document.addEventListener('playing',later,true);"
                + "document.addEventListener('loadedmetadata',later,true);"
                + "document.addEventListener('durationchange',later,true);"
                + "collect();})();";
        view.evaluateJavascript(script, null);
    }

    private void openHistoryPage() {
        startActivity(new Intent(this, HistoryActivity.class));
    }

    private void openSettingsPage() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void openCustomizePage() {
        startActivity(new Intent(this, CustomizeActivity.class));
    }

    private void openTabsPage() {
        hideKeyboard();
        urlBar.clearFocus();
        startActivity(new Intent(this, TabsActivity.class));
    }

    private String buildBackgroundJson() {
        String value = BackgroundStore.getValue(this, BackgroundStore.TARGET_HOME);
        int dim = BackgroundStore.getDim(this);
        String key = value + "|" + dim;
        if (key.equals(backgroundCacheKey)) {
            return backgroundCacheJson;
        }
        JSONObject json = new JSONObject();
        try {
            json.put("dim", dim);
            if (BackgroundStore.isCustom(value)) {
                String image = BackgroundManager.customDataUrl(this,
                        BackgroundStore.customFileName(value));
                if (image != null) {
                    json.put("type", "custom");
                    json.put("image", image);
                } else {
                    json.put("type", "default");
                    json.put("index", BackgroundStore.DEFAULT_INDEX);
                }
            } else {
                int index = BackgroundStore.defaultIndex(value);
                json.put("type", "default");
                json.put("index", index);
                if (BackgroundStore.isBitmapDefault(index)) {
                    String image = BackgroundManager.defaultDataUrl(this, index);
                    if (image != null) {
                        json.put("image", image);
                    }
                }
            }
        } catch (JSONException ignored) {
        }
        backgroundCacheKey = key;
        backgroundCacheJson = json.toString();
        return backgroundCacheJson;
    }

    private void shareUrl() {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, currentUrl);
        startActivity(Intent.createChooser(share, getString(R.string.share_chooser)));
    }

    private void copyUrl() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("URL", currentUrl));
            KsToast.show(this, R.string.url_copied);
        }
    }

    private void openInBrowser() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)));
        } catch (ActivityNotFoundException e) {
            KsToast.show(this, R.string.no_app_found);
        }
    }

    private void setupFindBar() {
        findBar = findViewById(R.id.findBar);
        findInput = findViewById(R.id.findInput);
        findCount = findViewById(R.id.findCount);
        findInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                runFind(text == null ? "" : text.toString());
            }
        });
        findInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                boolean enter = event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN;
                if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                    stepFind(true);
                    return true;
                }
                return false;
            }
        });
        findViewById(R.id.findPrev).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                stepFind(false);
            }
        });
        findViewById(R.id.findNext).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                stepFind(true);
            }
        });
        findViewById(R.id.findClose).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closeFindBar();
            }
        });
    }

    private void showFindBar() {
        if (webView == null || isHomeUrl(currentUrl)) {
            return;
        }
        if (findTarget != webView) {
            closeFindBar();
            findTarget = webView;
            findTarget.setFindListener(new WebView.FindListener() {
                @Override
                public void onFindResultReceived(int activeMatchOrdinal, int numberOfMatches,
                                                 boolean isDoneCounting) {
                    if (findTarget == null) {
                        return;
                    }
                    if (numberOfMatches == 0) {
                        if (isDoneCounting) {
                            findCount.setText(R.string.find_no_matches);
                        }
                        return;
                    }
                    int current = Math.max(0, activeMatchOrdinal) + 1;
                    findCount.setText(getString(R.string.find_match_count,
                            Math.min(current, numberOfMatches), numberOfMatches));
                }
            });
        }
        findBar.setVisibility(View.VISIBLE);
        findInput.requestFocus();
        findInput.setSelection(findInput.getText().length());
        findInput.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(findInput, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
        runFind(findInput.getText().toString());
    }

    private void runFind(String query) {
        if (findTarget == null) {
            return;
        }
        if (TextUtils.isEmpty(query)) {
            findTarget.clearMatches();
            findCount.setText("");
            return;
        }
        findTarget.findAllAsync(query);
    }

    private void stepFind(boolean forward) {
        if (findTarget == null) {
            return;
        }
        if (TextUtils.isEmpty(findInput.getText().toString())) {
            findInput.requestFocus();
            return;
        }
        findTarget.findNext(forward);
    }

    private void closeFindBar() {
        if (findBar == null || findBar.getVisibility() == View.GONE) {
            return;
        }
        WebView target = findTarget;
        findTarget = null;
        if (target != null) {
            target.clearMatches();
            target.setFindListener(null);
        }
        InputMethodManager imm = (InputMethodManager)
                getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(findInput.getWindowToken(), 0);
        }
        findInput.setText("");
        findInput.clearFocus();
        findCount.setText("");
        findBar.setVisibility(View.GONE);
        if (webView != null) {
            webView.requestFocus();
        }
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        }
    }

    private boolean openExternallyIfNeeded(Uri uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        if (scheme.equals("http") || scheme.equals("https") || scheme.equals("file") || scheme.equals("about") || scheme.equals("data")) {
            return false;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            KsToast.show(this, R.string.no_app_found);
        }
        return true;
    }

    private String normalizeWebUrl(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        Uri uri = Uri.parse(raw.trim());
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return null;
        }
        return TextUtils.isEmpty(uri.getHost()) ? null : uri.toString();
    }

    private String urlFromIntent(Intent intent) {
        if (intent == null) {
            return null;
        }
        String explicit = normalizeWebUrl(intent.getStringExtra(EXTRA_OPEN_URL));
        if (explicit != null) {
            return explicit;
        }
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            return normalizeWebUrl(intent.getDataString());
        }
        if (Intent.ACTION_SEND.equals(action)) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (TextUtils.isEmpty(text)) {
                return null;
            }
            String direct = normalizeWebUrl(text);
            if (direct != null) {
                return direct;
            }
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("https?://[^\\s]+").matcher(text);
            if (matcher.find()) {
                return normalizeWebUrl(matcher.group());
            }
        }
        return null;
    }

    static String cleanRecentName(String title, String url) {
        String safeUrl = url == null ? "" : url;
        String name = title == null ? "" : title.replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) {
            String host = safeUrl.isEmpty() ? null : Uri.parse(safeUrl).getHost();
            name = host == null ? safeUrl : host;
            if (name.startsWith("www.")) {
                name = name.substring(4);
            }
        }
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    private void recordHistory(String rawUrl, String title) {
        String url = normalizeWebUrl(rawUrl);
        if (url == null) {
            return;
        }
        HistoryRepository.getInstance(this).record(cleanRecentName(title, url), url);
    }

    private void recordRecent(String rawUrl, String title) {
        RecentsStore.record(this, title, rawUrl);
    }

    private boolean removeRecent(String rawUrl) {
        return RecentsStore.remove(this, rawUrl);
    }

    private boolean isBridgeAllowed(int tabId) {
        BrowserTab tab = tabManager.findTab(tabId);
        if (tab == null || tab.id != tabManager.getActiveTabId()) {
            return false;
        }
        return isHomeUrl(tab.url);
    }

    private void grantSiteNotifications(String host, boolean allowed) {
        SiteSettingsStore.setPermission(this, host, "notifications",
                allowed ? SiteSettingsStore.PERMISSION_ALLOWED
                        : SiteSettingsStore.PERMISSION_BLOCKED);
        if (webView != null) {
            String value = allowed ? "granted" : "denied";
            webView.evaluateJavascript("(function(){"
                    + "if(window.Notification){try{window.Notification.permission='"
                    + value + "';}catch(e){}}"
                    + "try{window.dispatchEvent(new Event('ksnotificationchange'));}"
                    + "catch(e){}})();", null);
        }
        KsToast.show(this, allowed ? R.string.notification_site_allowed
                : R.string.notification_site_blocked);
    }

    private String originOf(String rawUrl) {
        String normalized = normalizeWebUrl(rawUrl);
        if (normalized == null) {
            return null;
        }
        Uri uri = Uri.parse(normalized);
        String host = uri.getHost();
        if (host == null) {
            return null;
        }
        int port = uri.getPort();
        if (port <= 0) {
            port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        }
        return uri.getScheme().toLowerCase(Locale.US) + "://"
                + host.toLowerCase(Locale.US) + ":" + port;
    }

    private boolean sameOrigin(String first, String second) {
        String a = originOf(first);
        String b = originOf(second);
        return a != null && a.equals(b);
    }

    private void handleLoginPrompt(int tabId, String frameUrl, String payload) {
        if (tabManager == null || tabId != tabManager.getActiveTabId()) {
            return;
        }
        BrowserTab active = tabManager.getActiveTab();
        if (active == null || !sameOrigin(frameUrl, active.url)) {
            return;
        }
        if (TextUtils.isEmpty(payload) || payload.length() > 8192) {
            return;
        }
        try {
            JSONObject data = new JSONObject(payload);
            String rawUrl = data.optString("l", active.url);
            String name = data.optString("n", "");
            String username = data.optString("u", "");
            String password = data.optString("p", "");
            if (rawUrl.length() > 8192 || name.length() > 200
                    || username.length() > 256 || password.length() > 1024) {
                return;
            }
            handleLogin(tabId, rawUrl, name, username, password);
        } catch (JSONException ignored) {
        }
    }

    private boolean handleLogin(int tabId, String rawUrl, String name, String username,
                                String password) {
        if (privateTabs.contains(tabId)
                || !setting("autofill_offer_save", true)
                || TextUtils.isEmpty(password)) {
            return false;
        }
        final String url = normalizeWebUrl(rawUrl);
        if (url == null) {
            return false;
        }
        BrowserTab active = tabManager.getActiveTab();
        if (active == null || active.id != tabId || !sameOrigin(url, active.url)) {
            return false;
        }
        final CredentialStore store = CredentialStore.getInstance(this);
        if (store.matches(url, username, password)) {
            return false;
        }
        final String siteName = cleanRecentName(name, url);
        final String safeUsername = username == null ? "" : username;
        final String safePassword = password;
        String warning = null;
        if (store.findForUrl(url) != null) {
            warning = getString(R.string.login_warning_duplicate);
        }
        if (isWeakPassword(safePassword)) {
            warning = warning == null ? getString(R.string.login_warning_weak)
                    : warning + " " + getString(R.string.login_warning_weak);
        }
        final String loginWarning = warning;
        final String loginKey = url + "\n" + safeUsername + "\n" + safePassword.hashCode();
        synchronized (loginPromptLock) {
            long now = System.currentTimeMillis();
            if (loginDialogVisible
                    || (loginKey.equals(lastLoginKey) && now - lastLoginTime < 10000)) {
                return false;
            }
            loginDialogVisible = true;
            lastLoginKey = loginKey;
            lastLoginTime = now;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    resetLoginPrompt();
                    return;
                }
                LoginSaveDialog.show(MainActivity.this, siteName, url, safeUsername,
                        safePassword, loginWarning, new LoginSaveDialog.Listener() {
                            @Override
                            public void onSave(String savedUsername, String savedPassword) {
                                boolean saved = store.save(siteName, url, savedUsername,
                                        savedPassword);
                                KsToast.show(MainActivity.this, saved
                                        ? R.string.login_saved
                                        : R.string.credentials_unavailable);
                            }

                            @Override
                            public void onDismiss() {
                                resetLoginPrompt();
                            }
                        });
            }
        });
        return true;
    }

    private static boolean isWeakPassword(String password) {
        if (password == null || password.length() < 8) {
            return true;
        }
        String lower = password.toLowerCase(Locale.US);
        return lower.equals("password") || lower.equals("12345678")
                || lower.equals("qwerty123") || lower.equals("11111111");
    }

    private void resetLoginPrompt() {
        synchronized (loginPromptLock) {
            loginDialogVisible = false;
        }
    }

    private boolean isAdBlockEnabledFor(String url) {
        if (url == null || isHomeUrl(url)) {
            return false;
        }
        String host = SiteSettingsStore.hostOf(url);
        boolean enabled = SiteSettingsStore.getBoolean(this, host,
                SiteSettingsStore.KEY_ADBLOCK, AdBlocker.isEnabled(this));
        if (!enabled) {
            return false;
        }
        return !AdBlocker.pagePolicy(this, url).blockingDisabled;
    }

    private void injectAdBlock(WebView view, String url) {
        if (view == null || !isAdBlockEnabledFor(url)) {
            return;
        }
        String script = AdBlocker.pageScript(this, url);
        if (script != null) {
            view.evaluateJavascript(script, null);
        }
    }

    private void detectPasskeySupport(WebView view, String url) {
        if (view == null || url == null || !url.startsWith("http")) {
            return;
        }
        view.evaluateJavascript("(function(){try{"
                + "var c=window.PublicKeyCredential;"
                + "if(!c||typeof c.isUserVerifyingPlatformAuthenticatorAvailable"
                + "!=='function'){KSPortalNative.setPasskeySupport(false);return;}"
                + "c.isUserVerifyingPlatformAuthenticatorAvailable().then(function(v){"
                + "KSPortalNative.setPasskeySupport(!!v);"
                + "}).catch(function(){KSPortalNative.setPasskeySupport(false);});"
                + "}catch(e){KSPortalNative.setPasskeySupport(false);}})();", null);
    }

    private void injectWebAssist(WebView view, String url) {
        if (view == null || normalizeWebUrl(url) == null) {
            return;
        }
        boolean offerSave = setting("autofill_offer_save", true);
        boolean autoSignIn = setting("autofill_auto_sign_in", true);
        boolean autofillForms = setting("autofill_forms", true);
        boolean siteNotifications = setting(NotificationHelper.KEY_SITES, true);
        String notifPermission = SiteSettingsStore.getPermission(this,
                SiteSettingsStore.hostOf(url), "notifications",
                SiteSettingsStore.PERMISSION_ASK);
        boolean notificationsAllowed = siteNotifications
                && SiteSettingsStore.PERMISSION_ALLOWED.equals(notifPermission);
        boolean doNotTrack = setting("privacy_do_not_track", false);
        CredentialStore.Credential saved = null;
        if (autoSignIn || autofillForms) {
            saved = CredentialStore.getInstance(this).findForUrl(url);
        }
        String savedJson = "null";
        if (saved != null) {
            try {
                JSONObject object = new JSONObject();
                object.put("u", saved.username);
                object.put("p", saved.password);
                savedJson = object.toString()
                        .replace("\u2028", "\\u2028")
                        .replace("\u2029", "\\u2029");
            } catch (JSONException ignored) {
            }
        }
        String script = "(function(){"
                + "var OFFER=" + offerSave + ",AUTO=" + autoSignIn
                + ",FORMS=" + autofillForms + ",SITES=" + siteNotifications
                + ",DNT=" + doNotTrack + ",SAVED=" + savedJson
                + ",NOTIF_ALLOWED=" + notificationsAllowed + ";"
                + "if(!window.__ksBlobHook){window.__ksBlobHook=true;"
                + "document.addEventListener('click',function(e){var a=e.target;"
                + "while(a&&a.nodeType===1&&a.tagName!=='A'){a=a.parentElement;}"
                + "if(!a||!a.getAttribute)return;var href=a.href||'';"
                + "if(href.indexOf('blob:')!==0&&href.indexOf('data:')!==0)return;"
                + "var dl=a.getAttribute('download');if(!dl)return;e.preventDefault();"
                + "if(href.indexOf('data:')===0){try{KSPortalNative.saveBlob(href,dl,a.type||'');}"
                + "catch(x){}}else{try{fetch(href).then(function(r){return r.blob();})"
                + ".then(function(b){var reader=new FileReader();reader.onload=function(){"
                + "KSPortalNative.saveBlob(reader.result,dl,b.type||'');};"
                + "reader.readAsDataURL(b);});}catch(x){}}},true);}"
                + "if(DNT){try{Object.defineProperty(navigator,'doNotTrack',"
                + "{get:function(){return '1';},configurable:true});}catch(e){}"
                + "try{Object.defineProperty(window,'doNotTrack',"
                + "{value:'1',configurable:true});}catch(e){}}"
                + "if(!window.__ksSiteNotif){window.__ksSiteNotif=true;"
                + "var SN=function(t,o){o=o||{};"
                + "if(!SITES||SN.permission!=='granted'){return;}"
                + "try{window.KSPortalWeb&&window.KSPortalWeb.showSiteNotification("
                + "String(t||''),String(o.body||''),location.href);}catch(e){}};"
                + "SN.permission=NOTIF_ALLOWED?'granted':'default';"
                + "SN.requestPermission=function(cb){var r=SN.permission;"
                + "if(r==='default'&&SITES){try{window.KSPortalWeb&&"
                + "window.KSPortalWeb.requestSiteNotifications(location.href);}"
                + "catch(e){}}"
                + "if(typeof cb==='function'){setTimeout(function(){cb(SN.permission);},0);}"
                + "if(typeof Promise!=='undefined'){return Promise.resolve(SN.permission);}"
                + "return SN.permission;};"
                + "try{Object.defineProperty(window,'Notification',"
                + "{value:SN,configurable:true,writable:true});}"
                + "catch(e){window.Notification=SN;}}"
                + "function fire(el){try{"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));"
                + "el.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}}"
                + "function setVal(el,v){try{"
                + "var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:"
                + "window.HTMLInputElement.prototype;var d=Object.getOwnPropertyDescriptor(proto,'value');"
                + "if(d&&d.set){d.set.call(el,v);}else{el.value=v;}}catch(e){el.value=v;}fire(el);}"
                + "function closestEl(el,s){while(el&&el.nodeType===1){"
                + "var m=el.matches||el.webkitMatchesSelector||el.msMatchesSelector;"
                + "if(m&&m.call(el,s)){return el;}el=el.parentElement;}return null;}"
                + "function userField(root){var list=['input[autocomplete=username]',"
                + "'input[autocomplete=email]','input[type=email]',"
                + "'input[name*=user i]','input[id*=user i]',"
                + "'input[name*=email i]','input[id*=email i]','input[type=text]'];"
                + "for(var i=0;i<list.length;i++){try{var el=root.querySelector(list[i]);"
                + "if(el&&!el.disabled&&el.type!=='hidden'){return el;}}catch(e){}}"
                + "return null;}"
                + "function pwField(root){var list=root.querySelectorAll('input[type=password]');"
                + "for(var i=0;i<list.length;i++){var el=list[i];"
                + "if(!el.disabled&&el.type!=='hidden'){return el;}}return null;}"
                + "function candidate(form){var root=form||document;"
                + "var list=root.querySelectorAll('input[type=password]');"
                + "var p=null,count=0;for(var i=0;i<list.length;i++){var el=list[i];"
                + "if(!el.disabled&&el.type!=='hidden'){if(!p){p=el;}count++;}}"
                + "if(!p||!p.value||count>1){return null;}"
                + "var u=userField(root);return {u:u?u.value:'',p:p.value};}"
                + "function stash(c){try{c.n=document.title||'';c.l=location.href;"
                + "c.t=Date.now();sessionStorage.setItem('ks_pending_login',"
                + "JSON.stringify(c));}catch(e){}return c;}"
                + "function send(c){if(!c||!c.p||!OFFER){return;}try{"
                + "sessionStorage.removeItem('ks_pending_login');"
                + "window.prompt('__ks_login__',JSON.stringify({l:c.l||location.href,"
                + "n:c.n||document.title||'',u:c.u||'',p:c.p}));}catch(e){}}"
                + "document.addEventListener('submit',function(e){var f=e.target;"
                + "if(!f||!f.querySelector){return;}var c=candidate(f);if(!c){return;}"
                + "stash(c);setTimeout(function(){send(c);},700);},true);"
                + "document.addEventListener('click',function(e){var t=e.target;"
                + "if(!t){return;}var b=closestEl(t,'button,input[type=submit]');"
                + "if(!b){return;}var f=b.form||closestEl(b,'form');if(!f){return;}"
                + "var label=(b.innerText||b.value||'').toLowerCase();"
                + "if(b.type!=='submit'&&!/(log\\s*in|sign\\s*in|submit|continue|save)/.test(label))"
                + "{return;}var c=candidate(f);if(!c){return;}"
                + "stash(c);setTimeout(function(){send(c);},900);},true);"
                + "try{var raw=sessionStorage.getItem('ks_pending_login');"
                + "if(raw){var pending=JSON.parse(raw);"
                + "if(pending&&pending.p&&Date.now()-pending.t<300000){"
                + "setTimeout(function(){send(pending);},600);}}}catch(e){}"
                + "function fill(){if(!SAVED||(!AUTO&&!FORMS)){return;}"
                + "var p=pwField(document);if(!p){return;}"
                + "var f=p.form||closestEl(p,'form')||document;var u=userField(f);"
                + "var changed=false;"
                + "if(u&&!u.value&&(AUTO||FORMS)&&SAVED.u){setVal(u,SAVED.u);changed=true;}"
                + "if((AUTO||FORMS)&&!p.value&&SAVED.p){setVal(p,SAVED.p);changed=true;}"
                + "if(AUTO&&changed&&f&&f.tagName==='FORM'){try{"
                + "var k='ks_auto_'+location.href;"
                + "if(!sessionStorage.getItem(k)){sessionStorage.setItem(k,'1');"
                + "setTimeout(function(){try{if(f.requestSubmit){f.requestSubmit();}"
                + "else{f.submit();}}catch(e){}},900);}}catch(e){}}}"
                + "setTimeout(fill,350);setTimeout(fill,1200);"
                + "})();";
        view.evaluateJavascript(script, null);
    }

    private final class WebContentBridge {
        private final int tabId;

        WebContentBridge(int tabId) {
            this.tabId = tabId;
        }

        @JavascriptInterface
        public void saveReadingProgress(int percent) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)) {
                return;
            }
            BrowserTab tab = tabManager.findTab(tabId);
            if (tab == null || !isNetworkUrl(tab.url)) {
                return;
            }
            AdvancedStore.saveReadingProgress(MainActivity.this, tab.url,
                    Math.max(0, Math.min(100, percent)));
        }

        @JavascriptInterface
        public void saveZappedSelector(final String selector) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)
                    || TextUtils.isEmpty(selector) || selector.length() > 1000) {
                return;
            }
            final BrowserTab tab = tabManager.findTab(tabId);
            if (tab == null || !isNetworkUrl(tab.url)) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String host = SiteSettingsStore.hostOf(tab.url);
                    String existing = AdvancedStore.siteCss(MainActivity.this, host);
                    String css = (TextUtils.isEmpty(existing) ? "" : existing + "\n")
                            + selector + "{display:none!important;}";
                    boolean saved = AdvancedStore.setSiteCss(MainActivity.this, host, css);
                    KsToast.show(MainActivity.this, saved
                            ? R.string.dev_zapper_saved : R.string.dev_css_too_large);
                }
            });
        }

        @JavascriptInterface
        public void selectionAction(final String action, final String text) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)
                    || TextUtils.isEmpty(action) || action.length() > 32
                    || TextUtils.isEmpty(text) || text.length() > 4000) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (tabId == tabManager.getActiveTabId()
                            && !privateTabs.contains(tabId)) {
                        handleSelectionAction(action, text);
                    }
                }
            });
        }

        @JavascriptInterface
        public void setAudible(boolean audible) {
            if (privateTabs.contains(tabId)) {
                return;
            }
            tabManager.setAudible(tabId, audible);
        }

        @JavascriptInterface
        public void reportMedia(final String json) {
            if (TextUtils.isEmpty(json) || json.length() > 200000
                    || privateTabs.contains(tabId)) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (privateTabs.contains(tabId) || tabManager == null) {
                        return;
                    }
                    BrowserTab tab = tabManager.findTab(tabId);
                    if (tab == null || TextUtils.isEmpty(tab.url)
                            || isHomeUrl(tab.url)) {
                        return;
                    }
                    try {
                        JSONArray array = new JSONArray(json);
                        VideoSniffer.setPage(tabId, tab.url, tab.title);
                        VideoSniffer.ingestDom(tabId, array, tab.url, tab.title);
                    } catch (JSONException ignored) {
                        return;
                    }
                    if (tabManager.getActiveTabId() == tabId) {
                        updateMediaButton();
                    }
                }
            });
        }

        @JavascriptInterface
        public boolean showSiteNotification(String title, String body, String url) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)) {
                return false;
            }
            String safeUrl = normalizeWebUrl(url);
            BrowserTab active = tabManager.getActiveTab();
            if (safeUrl == null || active == null || !sameOrigin(safeUrl, active.url)) {
                return false;
            }
            String host = SiteSettingsStore.hostOf(active.url);
            if (!setting(NotificationHelper.KEY_SITES, true)
                    || !SiteSettingsStore.PERMISSION_ALLOWED.equals(
                    SiteSettingsStore.getPermission(MainActivity.this, host,
                            "notifications", SiteSettingsStore.PERMISSION_ASK))) {
                return false;
            }
            String safeTitle = title == null ? "" : title;
            String safeBody = body == null ? "" : body;
            if (safeTitle.length() > 200 || safeBody.length() > 1000) {
                return false;
            }
            NotificationHelper.siteNotification(MainActivity.this, host, safeTitle,
                    safeBody, safeUrl);
            return true;
        }

        @JavascriptInterface
        public boolean requestSiteNotifications(String url) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)) {
                return false;
            }
            String safeUrl = normalizeWebUrl(url);
            BrowserTab active = tabManager.getActiveTab();
            if (safeUrl == null || active == null || !sameOrigin(safeUrl, active.url)) {
                return false;
            }
            if (!setting(NotificationHelper.KEY_SITES, true)) {
                return false;
            }
            final String host = SiteSettingsStore.hostOf(active.url);
            if (TextUtils.isEmpty(host)) {
                return false;
            }
            final String current = SiteSettingsStore.getPermission(MainActivity.this,
                    host, "notifications", SiteSettingsStore.PERMISSION_ASK);
            if (!SiteSettingsStore.PERMISSION_ASK.equals(current)) {
                return SiteSettingsStore.PERMISSION_ALLOWED.equals(current);
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    synchronized (notificationPromptLock) {
                        long now = System.currentTimeMillis();
                        Long last = notificationPromptTimes.get(host);
                        if (last != null && now - last < 60000) {
                            return;
                        }
                        notificationPromptTimes.put(host, now);
                    }
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    KsDialog.confirm(MainActivity.this, R.string.notification_site_title,
                            getString(R.string.notification_site_message, host),
                            R.string.dialog_block, R.string.permission_allow, false,
                            new KsDialog.Action() {
                                @Override
                                public void run() {
                                    grantSiteNotifications(host, true);
                                }
                            },
                            new KsDialog.Action() {
                                @Override
                                public void run() {
                                    grantSiteNotifications(host, false);
                                }
                            }, null);
                }
            });
            return false;
        }
    }

    private final class PortalBridge {
        private final int tabId;

        PortalBridge(int tabId) {
            this.tabId = tabId;
        }

        private boolean allowed() {
            return isBridgeAllowed(tabId);
        }

        @JavascriptInterface
        public boolean consumeLaunchLoader() {
            if (!allowed()) {
                return false;
            }
            boolean show = launchLoaderPending;
            launchLoaderPending = false;
            return show;
        }

        @JavascriptInterface
        public void setPasskeySupport(boolean available) {
            settingsPrefs.edit()
                    .putBoolean("passkey_supported", available)
                    .putLong("passkey_checked", System.currentTimeMillis())
                    .apply();
        }

        @JavascriptInterface
        public boolean openDownloads() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openDownloadsPage();
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openHistory() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openHistoryPage();
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openSettings() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openSettingsPage();
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openAbout() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startActivity(new Intent(MainActivity.this, AboutActivity.class));
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openUpdate() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startActivity(new Intent(MainActivity.this, UpdateActivity.class));
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openCustomize() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openCustomizePage();
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openHomeLayout() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    startActivity(new Intent(MainActivity.this, HomeLayoutActivity.class));
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean openTabs() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openTabsPage();
                }
            });
            return true;
        }

        @JavascriptInterface
        public boolean startVoiceSearch() {
            if (!allowed()) {
                return false;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing()) {
                        MainActivity.this.startPortalVoiceSearch();
                    }
                }
            });
            return true;
        }

        @JavascriptInterface
        public void cancelVoiceSearch() {
            if (!allowed()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    voiceSearchPendingPermission = false;
                    stopPortalSpeechRecognizer(true);
                }
            });
        }

        @JavascriptInterface
        public int getTabCount() {
            if (!allowed()) {
                return 0;
            }
            return tabManager.getTabs().size();
        }

        @JavascriptInterface
        public String getUpdateState() {
            if (!allowed()) {
                return "{}";
            }
            return UpdateManager.getInstance(MainActivity.this).getStateJson();
        }

        @JavascriptInterface
        public String getBackground() {
            if (!allowed()) {
                return "{}";
            }
            return buildBackgroundJson();
        }

        @JavascriptInterface
        public String getPopupStyle() {
            if (!allowed()) {
                return "{}";
            }
            return DialogStyleStore.json(MainActivity.this);
        }

        @JavascriptInterface
        public String getPageStyle() {
            if (!allowed()) {
                return "{}";
            }
            return PageStyleStore.json(MainActivity.this);
        }

        @JavascriptInterface
        public boolean isLowEndDevice() {
            if (!allowed()) {
                return false;
            }
            ActivityManager manager = (ActivityManager)
                    getSystemService(ACTIVITY_SERVICE);
            if (manager == null) {
                return false;
            }
            if (manager.isLowRamDevice()) {
                return true;
            }
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            long threshold = 4L * 1024L * 1024L * 1024L;
            return info.totalMem > 0 && info.totalMem <= threshold;
        }

        @JavascriptInterface
        public String getSearchEngine() {
            if (!allowed()) {
                return SearchEngine.DEFAULT;
            }
            return SearchEngine.getKey(MainActivity.this);
        }

        @JavascriptInterface
        public String getSearchTemplate() {
            if (!allowed()) {
                return "";
            }
            return SearchEngine.template(MainActivity.this);
        }

        @JavascriptInterface
        public String getHomeLayout() {
            if (!allowed()) {
                return "";
            }
            return HomeLayoutStore.json(MainActivity.this);
        }

        @JavascriptInterface
        public String getAiMode() {
            if (!allowed()) {
                return AiModeEngine.DEFAULT;
            }
            return AiModeEngine.getKey(MainActivity.this);
        }

        @JavascriptInterface
        public boolean savePage(String html, String title) {
            if (tabId != tabManager.getActiveTabId() || privateTabs.contains(tabId)) {
                return false;
            }
            BrowserTab tab = tabManager.findTab(tabId);
            if (tab == null || html == null || html.length() > 8 * 1024 * 1024) {
                return false;
            }
            String clean = cleanRecentName(title, tab.url);
            if (TextUtils.isEmpty(clean)) {
                clean = "page";
            }
            String name = clean + ".html";
            DownloadItem item = DownloadRepository.getInstance(MainActivity.this)
                    .saveBytes(html.getBytes(java.nio.charset.Charset.forName("UTF-8")),
                            name, "text/html", tab.url);
            if (item == null || item.status == DownloadItem.STATUS_FAILED) {
                KsToast.show(MainActivity.this, R.string.download_start_failed);
                return false;
            }
            KsToast.show(MainActivity.this,
                    getString(R.string.download_started, item.fileName));
            return true;
        }

        @JavascriptInterface
        public boolean saveBlob(String dataUrl, String name, String mimeType) {
            if (tabManager.findTab(tabId) == null) {
                return false;
            }
            if (privateTabs.contains(tabId)) {
                KsToast.show(MainActivity.this, R.string.private_download_blocked);
                return false;
            }
            return saveDataUrl(dataUrl, name, mimeType);
        }

        @JavascriptInterface
        public boolean getPrivateMode() {
            return allowed() && privateTabs.contains(tabId);
        }

        @JavascriptInterface
        public boolean setPrivateMode(final boolean enabled) {
            if (!allowed()) {
                return false;
            }
            if (enabled) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        runWithPrivateUnlock(new Runnable() {
                            @Override
                            public void run() {
                                privateTabs.add(tabId);
                                tabManager.setPrivate(tabId, true);
                                if (privateTabHosts.get(tabId) == null) {
                                    privateTabHosts.put(tabId, new ArrayList<String>());
                                }
                                applyScreenSecurity();
                            }
                        });
                    }
                });
            } else {
                privateTabs.remove(tabId);
                clearPrivateTabData(tabId);
                clearPrivateSessionIfDone();
                tabManager.setPrivate(tabId, false);
                applyScreenSecurity();
            }
            return true;
        }

        @JavascriptInterface
        public String getRecents() {
            if (!allowed()) {
                return "[]";
            }
            return RecentsStore.getAll(MainActivity.this).toString();
        }

        @JavascriptInterface
        public boolean addRecent(String name, String url) {
            if (!allowed()) {
                return false;
            }
            recordRecent(url, name);
            return true;
        }

        @JavascriptInterface
        public boolean removeRecent(String url) {
            return allowed() && MainActivity.this.removeRecent(url);
        }

        @JavascriptInterface
        public String getBookmarks() {
            if (!allowed()) {
                return "[]";
            }
            return BookmarkRepository.getAll(MainActivity.this);
        }

        @JavascriptInterface
        public boolean setBookmarks(String json) {
            return allowed() && BookmarkRepository.setAll(MainActivity.this, json);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && event.isCtrlPressed()) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_T:
                    tabManager.addTab(newTabUrl(), 0);
                    syncActiveTab();
                    return true;
                case KeyEvent.KEYCODE_W:
                    closeActiveTab();
                    return true;
                case KeyEvent.KEYCODE_R:
                    if (webView != null) {
                        webView.reload();
                    }
                    return true;
                case KeyEvent.KEYCODE_F:
                    showFindBar();
                    return true;
                case KeyEvent.KEYCODE_L:
                    urlBar.requestFocus();
                    urlBar.selectAll();
                    InputMethodManager imm = (InputMethodManager) getSystemService(
                            INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
                    }
                    return true;
                default:
                    break;
            }
        }
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && event.isAltPressed()) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                    && webView != null && webView.canGoBack()) {
                webView.goBack();
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                    && webView != null && webView.canGoForward()) {
                webView.goForward();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void injectAudioWatcher(WebView view, BrowserTab tab) {
        if (view == null) {
            return;
        }
        String script = "(function(){if(window.__ksAudioWatch){return;}window.__ksAudioWatch=1;"
                + "function report(){var playing=false;var items=document.querySelectorAll('audio,video');"
                + "for(var i=0;i<items.length;i++){var m=items[i];"
                + "if(window.__ksMuted){m.muted=true;}"
                + "if(!m.paused&&!m.ended&&m.readyState>2){playing=true;}}"
                + "if(playing!==window.__ksAudible){window.__ksAudible=playing;"
                + "try{KSPortalWeb.setAudible(playing);}catch(e){}}}"
                + "setInterval(report,1000);report();})();";
        view.evaluateJavascript(script, null);
        appliedMuteState.remove(tab.id);
        applyMuteState(tab);
    }

    private void applyMuteState(BrowserTab tab) {
        if (tab == null) {
            return;
        }
        WebView view = tabViews.get(tab.id);
        Boolean applied = appliedMuteState.get(tab.id);
        if (view == null || (applied != null && applied.booleanValue() == tab.muted)) {
            return;
        }
        appliedMuteState.put(tab.id, Boolean.valueOf(tab.muted));
        String script = tab.muted
                ? "(function(){window.__ksMuted=true;var i=document.querySelectorAll('audio,video');"
                + "for(var n=0;n<i.length;n++){i[n].muted=true;}})();"
                : "(function(){window.__ksMuted=false;})();";
        view.evaluateJavascript(script, null);
    }

    private void applyMuteStates() {
        if (tabManager == null) {
            return;
        }
        for (BrowserTab tab : tabManager.getTabs()) {
            applyMuteState(tab);
        }
    }

    private void closeActiveTab() {
        BrowserTab tab = tabManager.getActiveTab();
        if (tab == null) {
            return;
        }
        tabManager.closeTab(tab.id);
        syncActiveTab();
    }

    private void reopenClosedTab() {
        if (tabManager.reopenLastClosed() == null) {
            KsToast.show(this, R.string.tool_no_closed_tabs);
            return;
        }
        syncActiveTab();
    }

    private void toggleMuteSite() {
        if (webView == null || isHomeUrl(webView.getUrl())) {
            return;
        }
        String host = webView.getUrl() == null ? "" : Uri.parse(webView.getUrl()).getHost();
        if (TextUtils.isEmpty(host)) {
            return;
        }
        boolean soundOn = SiteSettingsStore.getBoolean(this, host,
                SiteSettingsStore.KEY_SOUND, true);
        SiteSettingsStore.setBoolean(this, host, SiteSettingsStore.KEY_SOUND, !soundOn);
        KsToast.show(this, soundOn ? R.string.tool_site_muted
                : R.string.tool_site_unmuted);
        webView.reload();
    }

    @Override
    public void onBackPressed() {
        if (fullscreenView != null) {
            exitFullscreen(true);
            return;
        }
        if (urlBarSearchMode) {
            hideKeyboard();
            setUrlBarSearchMode(false);
            urlBar.clearFocus();
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        voiceSearchPendingPermission = false;
        stopPortalSpeechRecognizer(true);
        if (videoSourceSheet != null) {
            videoSourceSheet.dismiss();
            videoSourceSheet = null;
        }
        mediaHandler.removeCallbacksAndMessages(null);
        suggestionGeneration++;
        suggestionHandler.removeCallbacksAndMessages(null);
        suggestionFetch = null;
        if (suggestionPopup != null) {
            suggestionPopup.dismiss();
            suggestionPopup = null;
        }
        suggestionItems.clear();
        suggestionAdapter = null;
        if (isFinishing()) {
            boolean hadPrivateData = !privateTabHosts.isEmpty();
            TabPreviewStore.clear();
            clearAllPrivateData();
            if (hadPrivateData) {
                clearPrivateCache();
            }
        }
        if (tabManager != null) {
            tabManager.removeListener(tabsListener);
        }
        if (updateManager != null && updateListener != null) {
            updateManager.removeListener(updateListener);
        }
        if (faviconLoader != null) {
            faviconLoader.shutdownNow();
        }
        if (readAloud != null) {
            readAloud.shutdown();
            readAloud = null;
        }
        for (WebView tabView : tabViews.values()) {
            if (webContainer != null) {
                webContainer.removeView(tabView);
            }
            tabView.removeJavascriptInterface("KSPortalNative");
            tabView.removeJavascriptInterface("KSPortalWeb");
            tabView.stopLoading();
            tabView.destroy();
        }
        tabViews.clear();
        webView = null;
        if (mediaReceiver != null) {
            try {
                unregisterReceiver(mediaReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            mediaReceiver = null;
        }
        if (bookmarksReceiver != null) {
            try {
                unregisterReceiver(bookmarksReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            bookmarksReceiver = null;
        }
        cancelMediaNotification();
        super.onDestroy();
    }
}
