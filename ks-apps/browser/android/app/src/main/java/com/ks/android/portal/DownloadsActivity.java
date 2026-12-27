package com.ks.android.portal;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.webkit.MimeTypeMap;
import android.webkit.WebSettings;

import java.io.File;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class DownloadsActivity extends Activity {
    private static final int MENU_OPEN = 1;
    private static final int MENU_RENAME = 2;
    private static final int MENU_SHARE = 3;
    private static final int MENU_DELETE = 4;
    private static final int MENU_CANCEL = 5;
    private static final int MENU_RETRY = 6;
    private static final int MENU_PAUSE = 7;
    private static final int MENU_RESUME = 8;
    private static final int MENU_SIGN_IN = 9;
    private static final int MENU_OPEN_WITH = 10;
    private static final int MENU_START_NOW = 13;
    private static final int MENU_FILE_INFO = 15;
    private static final int MENU_COPY_URL = 16;
    private static final int MENU_REDOWNLOAD = 17;
    private static final int ROW_SECTION = 0;
    private static final int ROW_DOWNLOAD = 1;

    private DownloadRepository repository;
    private ApkInfoLoader apkInfoLoader;
    private MediaThumbnailLoader thumbnailLoader;
    private int iconPadding;
    private ListView listView;
    private View emptyView;
    private TextView pathLabel;
    private View titleBox;
    private View searchBox;
    private ImageButton searchButton;
    private EditText search;
    private boolean searchOpen;
    private DownloadAdapter adapter;
    private DateFormat sectionDateFormat;
    private final List<Row> rows = new ArrayList<Row>();
    private final List<DownloadItem> visible = new ArrayList<DownloadItem>();
    private String query = "";
    private int sortMode;
    private int filterMode;
    private boolean selectionMode;
    private final java.util.Set<Long> selected = new java.util.HashSet<Long>();
    private View selectionBar;
    private TextView selectionCount;

    private final DownloadRepository.Listener downloadListener = new DownloadRepository.Listener() {
        @Override
        public void onDownloadsChanged() {
            refreshList();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_downloads);

        repository = DownloadRepository.getInstance(this);
        apkInfoLoader = new ApkInfoLoader(this);
        thumbnailLoader = new MediaThumbnailLoader(this);
        sectionDateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM);
        iconPadding = Math.round(9 * getResources().getDisplayMetrics().density);
        listView = findViewById(R.id.downloadsList);
        emptyView = findViewById(R.id.downloadsEmpty);
        pathLabel = findViewById(R.id.downloadPathLabel);
        titleBox = findViewById(R.id.downloadTitleBox);
        searchBox = findViewById(R.id.downloadSearchBox);
        searchButton = findViewById(R.id.downloadSearchButton);
        search = findViewById(R.id.downloadSearch);
        ImageButton back = findViewById(R.id.downloadsBack);
        View pathEdit = findViewById(R.id.downloadPathEdit);
        ImageButton filterButton = findViewById(R.id.downloadFilterButton);
        ImageButton addLink = findViewById(R.id.downloadAddLink);
        selectionBar = findViewById(R.id.downloadSelectionBar);
        selectionCount = findViewById(R.id.downloadSelectionCount);
        View selectAll = findViewById(R.id.downloadSelectAll);
        View deleteSelected = findViewById(R.id.downloadDeleteSelected);
        View closeSelection = findViewById(R.id.downloadSelectionClose);
        sortMode = getPreferences(MODE_PRIVATE).getInt("sort", 0);
        filterMode = getPreferences(MODE_PRIVATE).getInt("filter", 0);

        adapter = new DownloadAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);

        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        View.OnClickListener pathClick = new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(DownloadsActivity.this, DownloadPathActivity.class));
            }
        };
        pathEdit.setOnClickListener(pathClick);
        pathLabel.setOnClickListener(pathClick);
        filterButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showSortFilter();
            }
        });
        addLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                promptDownloadLink();
            }
        });
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSearch();
            }
        });
        search.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    Drawable end = search.getCompoundDrawablesRelative()[2];
                    if (end != null) {
                        int closeLeft = search.getWidth() - search.getPaddingEnd()
                                - end.getBounds().width() - dp(10);
                        if (event.getX() >= closeLeft) {
                            closeSearch();
                            return true;
                        }
                    }
                }
                return false;
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                query = text.toString().trim();
                refreshList();
            }

            @Override
            public void afterTextChanged(Editable text) {
            }
        });
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= rows.size()) {
                    return;
                }
                Row row = rows.get(position);
                if (row.type != ROW_DOWNLOAD) {
                    return;
                }
                DownloadItem item = row.item;
                if (selectionMode) {
                    toggleSelection(item);
                    return;
                }
                if (item.status == DownloadItem.STATUS_COMPLETED) {
                    openItem(item);
                } else if (item.status == DownloadItem.STATUS_FAILED
                        || item.status == DownloadItem.STATUS_CANCELLED
                        || DownloadRepository.ERROR_WAITING_WIFI.equals(item.error)) {
                    showItemMenu(view.findViewById(R.id.downloadMore), item);
                }
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position,
                                           long id) {
                if (position < 0 || position >= rows.size()) {
                    return false;
                }
                Row row = rows.get(position);
                if (row.type != ROW_DOWNLOAD) {
                    return false;
                }
                if (!selectionMode) {
                    selectionMode = true;
                    selectionBar.setVisibility(View.VISIBLE);
                }
                toggleSelection(row.item);
                return true;
            }
        });
        selectAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (selected.size() == visible.size()) {
                    selected.clear();
                } else {
                    selected.clear();
                    for (DownloadItem item : visible) {
                        selected.add(Long.valueOf(item.id));
                    }
                }
                refreshList();
            }
        });
        deleteSelected.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmDeleteSelected();
            }
        });
        closeSelection.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                endSelection();
            }
        });

        refreshPath();
        refreshList();
    }

    private void openSearch() {
        if (searchOpen) {
            return;
        }
        searchOpen = true;
        applySearchLayout();
        search.requestFocus();
        search.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getSystemService(
                        INPUT_METHOD_SERVICE);
                if (imm != null && searchOpen) {
                    imm.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private void closeSearch() {
        if (!searchOpen) {
            return;
        }
        search.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(
                INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        }
        searchOpen = false;
        applySearchLayout();
        if (search.length() > 0) {
            search.setText("");
        }
        query = "";
        refreshList();
    }

    private void applySearchLayout() {
        int widthDp = screenWidthDp();
        boolean shortScreen = widthDp < 480;
        search.setHint(widthDp < 380
                ? R.string.shortcut_search : R.string.downloads_search_hint);
        if (searchOpen) {
            searchButton.setVisibility(View.GONE);
            search.setVisibility(View.VISIBLE);
            titleBox.setVisibility(shortScreen ? View.GONE : View.VISIBLE);
            LinearLayout.LayoutParams titleParams =
                    (LinearLayout.LayoutParams) titleBox.getLayoutParams();
            titleParams.width = 0;
            titleParams.weight = shortScreen ? 0f : 1f;
            titleBox.setLayoutParams(titleParams);
            LinearLayout.LayoutParams boxParams =
                    (LinearLayout.LayoutParams) searchBox.getLayoutParams();
            boxParams.width = 0;
            boxParams.weight = 1f;
            searchBox.setLayoutParams(boxParams);
        } else {
            searchButton.setVisibility(View.VISIBLE);
            search.setVisibility(View.GONE);
            titleBox.setVisibility(View.VISIBLE);
            LinearLayout.LayoutParams titleParams =
                    (LinearLayout.LayoutParams) titleBox.getLayoutParams();
            titleParams.width = 0;
            titleParams.weight = 1f;
            titleBox.setLayoutParams(titleParams);
            LinearLayout.LayoutParams boxParams =
                    (LinearLayout.LayoutParams) searchBox.getLayoutParams();
            boxParams.width = LinearLayout.LayoutParams.WRAP_CONTENT;
            boxParams.weight = 0f;
            searchBox.setLayoutParams(boxParams);
        }
    }

    private int screenWidthDp() {
        Configuration configuration = getResources().getConfiguration();
        int widthDp = configuration.screenWidthDp;
        if (widthDp <= 0) {
            float density = getResources().getDisplayMetrics().density;
            widthDp = Math.round(getResources().getDisplayMetrics().widthPixels
                    / density);
        }
        return widthDp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (searchOpen) {
            closeSearch();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (searchOpen) {
            applySearchLayout();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        repository.addListener(downloadListener);
        refreshList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPath();
        repository.resumeWifiQueue();
        refreshList();
        BackgroundManager.apply(this, BackgroundStore.TARGET_DOWNLOADS);
    }

    @Override
    protected void onStop() {
        repository.removeListener(downloadListener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        apkInfoLoader.shutdownNow();
        thumbnailLoader.shutdownNow();
        super.onDestroy();
    }

    private void refreshPath() {
        pathLabel.setText(repository.getAbsoluteDisplayPath(repository.getRelativePath()));
    }

    private void promptDownloadLink() {
        KsDialog.input(this, R.string.download_add_link, "", R.string.download_link_hint,
                R.string.download_confirm_action,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String value) {
                        String url = value == null ? "" : value.trim();
                        Uri uri = null;
                        try {
                            uri = Uri.parse(url);
                        } catch (Exception ignored) {
                        }
                        if (uri == null || uri.getHost() == null
                                || (!"http".equalsIgnoreCase(uri.getScheme())
                                && !"https".equalsIgnoreCase(uri.getScheme()))) {
                            KsToast.show(DownloadsActivity.this,
                                    R.string.download_link_invalid);
                            return false;
                        }
                        String kind = VideoSniffer.kindOf(url);
                        if ("dash".equals(kind)) {
                            KsToast.show(DownloadsActivity.this,
                                    R.string.video_dash_unsupported);
                            return false;
                        }
                        if (kind == null) {
                            Intent intent = new Intent(DownloadsActivity.this,
                                    MainActivity.class);
                            intent.putExtra(MainActivity.EXTRA_OPEN_URL, url);
                            startActivity(intent);
                            KsToast.show(DownloadsActivity.this,
                                    R.string.download_link_opened_page);
                            return true;
                        }
                        final String mediaUrl = url;
                        final String mime = mediaMime(url, kind);
                        String userAgent;
                        try {
                            userAgent = WebSettings.getDefaultUserAgent(
                                    DownloadsActivity.this);
                        } catch (Exception exception) {
                            userAgent = "";
                        }
                        final String finalUserAgent = userAgent;
                        final DownloadRepository repo = DownloadRepository.getInstance(
                                DownloadsActivity.this);
                        String name = repo.suggestFileName(url, null, mime);
                        DownloadConfirmDialog.show(DownloadsActivity.this, url, name,
                                repo.getDisplayPath(),
                                new DownloadConfirmDialog.Listener() {
                                    @Override
                                    public void onDownload(String fileName) {
                                        DownloadItem item = repo.startDownload(mediaUrl,
                                                finalUserAgent, null, mime, 0, null,
                                                fileName);
                                        if (item == null
                                                || item.status == DownloadItem.STATUS_FAILED) {
                                            KsToast.show(DownloadsActivity.this,
                                                    R.string.download_start_failed);
                                        } else {
                                            KsToast.show(DownloadsActivity.this,
                                                    getString(R.string.download_started,
                                                            item.fileName));
                                        }
                                    }
                                });
                        return true;
                    }
                });
    }

    private static String mediaMime(String url, String kind) {
        if ("hls".equals(kind)) {
            return "application/vnd.apple.mpegurl";
        }
        String extension = MimeTypeMap.getFileExtensionFromUrl(url);
        if (!TextUtils.isEmpty(extension)) {
            String mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(extension.toLowerCase(Locale.US));
            if (!TextUtils.isEmpty(mime)) {
                return mime;
            }
        }
        return "audio".equals(kind) ? "audio/mpeg" : "video/mp4";
    }

    private void showSortFilter() {
        int[] ids = new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
        int[] labels = new int[]{
                R.string.sort_newest, R.string.sort_oldest, R.string.sort_name,
                R.string.sort_size, R.string.filter_all, R.string.filter_active,
                R.string.filter_completed, R.string.filter_failed,
                R.string.filter_videos, R.string.download_resume_all,
                R.string.download_retry_all,
                repository.isWifiOnly() ? R.string.download_wifi_only_on
                        : R.string.download_wifi_only_off};
        int checked = filterMode > 0 ? 4 + filterMode : sortMode;
        int[] icons = new int[]{
                R.drawable.ic_sort, R.drawable.ic_sort, R.drawable.ic_sort,
                R.drawable.ic_sort, R.drawable.ic_filter, R.drawable.ic_play,
                R.drawable.ic_check_dark, R.drawable.ic_close, R.drawable.ic_play,
                R.drawable.ic_play, R.drawable.ic_menu_reload, R.drawable.ic_wifi};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true)
                    .rowHeight(35).fillWidth()
                    .checked(i == checked);
        }
        KsDialog.menu(this, R.string.downloads_filter, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == 9) {
                            resumeAll();
                            return;
                        }
                        if (index == 10) {
                            retryAll();
                            return;
                        }
                        if (index == 11) {
                            boolean enabled = !repository.isWifiOnly();
                            DownloadRepository.setWifiOnly(DownloadsActivity.this, enabled);
                            KsToast.show(DownloadsActivity.this, enabled
                                    ? R.string.download_wifi_only_toast_on
                                    : R.string.download_wifi_only_toast_off);
                            return;
                        }
                        if (index < 4) {
                            sortMode = index;
                        } else {
                            filterMode = index - 4;
                        }
                        getPreferences(MODE_PRIVATE).edit()
                                .putInt("sort", sortMode)
                                .putInt("filter", filterMode).apply();
                        refreshList();
                    }
                });
    }

    private void resumeAll() {
        int count = 0;
        for (DownloadItem item : repository.getItems()) {
            if (item.status == DownloadItem.STATUS_PAUSED
                    && repository.resume(item.id)) {
                count++;
            }
        }
        KsToast.show(this, getString(R.string.download_resume_all_done, count));
    }

    private void retryAll() {
        int count = 0;
        for (DownloadItem item : repository.getItems()) {
            if ((item.status == DownloadItem.STATUS_FAILED
                    || item.status == DownloadItem.STATUS_CANCELLED)
                    && repository.retry(item.id)) {
                count++;
            }
        }
        KsToast.show(this, getString(R.string.download_retry_all_done, count));
    }

    private void toggleSelection(DownloadItem item) {
        Long key = Long.valueOf(item.id);
        if (!selected.remove(key)) {
            selected.add(key);
        }
        if (selected.isEmpty()) {
            endSelection();
            return;
        }
        refreshList();
    }

    private void endSelection() {
        selectionMode = false;
        selected.clear();
        if (selectionBar != null) {
            selectionBar.setVisibility(View.GONE);
        }
        refreshList();
    }

    private void updateSelectionBar() {
        if (selectionBar == null) {
            return;
        }
        selectionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        if (selectionMode) {
            selectionCount.setText(getString(R.string.download_selected_count,
                    selected.size()));
        }
    }

    private void confirmDeleteSelected() {
        final List<Long> ids = new ArrayList<Long>(selected);
        if (ids.isEmpty()) {
            return;
        }
        KsDialog.confirmDanger(this, R.string.download_delete_selected_title,
                getString(R.string.download_delete_selected_message, ids.size()),
                R.string.download_cancel, R.string.download_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        int deleted = 0;
                        for (Long id : ids) {
                            repository.delete(id.longValue());
                            deleted++;
                        }
                        KsToast.show(DownloadsActivity.this,
                                getString(R.string.download_deleted_selected, deleted));
                        endSelection();
                    }
                });
    }

    private boolean matchesFilter(DownloadItem item) {
        switch (filterMode) {
            case 1:
                return item.status == DownloadItem.STATUS_PENDING
                        || item.status == DownloadItem.STATUS_DOWNLOADING
                        || item.status == DownloadItem.STATUS_PAUSED;
            case 2:
                return item.status == DownloadItem.STATUS_COMPLETED;
            case 3:
                return item.status == DownloadItem.STATUS_FAILED
                        || item.status == DownloadItem.STATUS_CANCELLED;
            case 4:
                return mediaKind(item) != 0;
            default:
                return true;
        }
    }

    private void refreshList() {
        List<DownloadItem> all = repository.getItems();
        String needle = query.toLowerCase(Locale.US);
        visible.clear();
        for (DownloadItem item : all) {
            if (matches(item, needle) && matchesFilter(item)) {
                visible.add(item);
            }
        }
        Collections.sort(visible, new Comparator<DownloadItem>() {
            @Override
            public int compare(DownloadItem left, DownloadItem right) {
                switch (sortMode) {
                    case 1:
                        return Long.compare(left.createdAt, right.createdAt);
                    case 2:
                        return left.fileName.compareToIgnoreCase(right.fileName);
                    case 3:
                        return Long.compare(right.totalBytes, left.totalBytes);
                    default:
                        return Long.compare(right.createdAt, left.createdAt);
                }
            }
        });
        if (selectionMode) {
            java.util.Set<Long> available = new java.util.HashSet<Long>();
            for (DownloadItem item : visible) {
                available.add(Long.valueOf(item.id));
            }
            selected.retainAll(available);
            if (selected.isEmpty()) {
                selectionMode = false;
            }
        }
        rows.clear();
        boolean groupByDate = sortMode == 0 || sortMode == 1;
        long todayStart = startOfDay(System.currentTimeMillis());
        long yesterdayStart = shiftDay(todayStart, -1);
        long previousBucket = Long.MIN_VALUE;
        for (DownloadItem item : visible) {
            if (groupByDate) {
                long bucket = startOfDay(item.createdAt);
                if (bucket != previousBucket) {
                    rows.add(Row.section(sectionLabelFor(bucket, todayStart, yesterdayStart)));
                    previousBucket = bucket;
                }
            }
            rows.add(Row.download(item));
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateSelectionBar();
    }

    private boolean matches(DownloadItem item, String needle) {
        if (needle.isEmpty()) {
            return true;
        }
        return contains(item.fileName, needle)
                || contains(item.url, needle)
                || contains(item.filePath, needle)
                || contains(statusLabel(item), needle)
                || contains(item.error, needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.US).contains(needle);
    }

    private String sectionLabelFor(long bucket, long todayStart, long yesterdayStart) {
        if (bucket == todayStart) {
            return getString(R.string.download_today);
        }
        if (bucket == yesterdayStart) {
            return getString(R.string.download_yesterday);
        }
        return sectionDateFormat.format(new Date(bucket));
    }

    private static long startOfDay(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private static long shiftDay(long time, int days) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        calendar.add(Calendar.DAY_OF_YEAR, days);
        return calendar.getTimeInMillis();
    }

    private String statusLabel(DownloadItem item) {
        switch (item.status) {
            case DownloadItem.STATUS_PENDING:
                return getString(DownloadRepository.ERROR_WAITING_WIFI.equals(item.error)
                        ? R.string.download_waiting_wifi : R.string.download_waiting);
            case DownloadItem.STATUS_DOWNLOADING:
                return getString(R.string.download_downloading);
            case DownloadItem.STATUS_PAUSED:
                return getString(R.string.download_paused);
            case DownloadItem.STATUS_COMPLETED:
                return getString(R.string.download_completed);
            case DownloadItem.STATUS_CANCELLED:
                return getString(R.string.download_cancelled);
            case DownloadItem.STATUS_FAILED:
            default:
                return getString(R.string.download_failed);
        }
    }

    private String statusLine(DownloadItem item) {
        String separator = " \u00B7 ";
        switch (item.status) {
            case DownloadItem.STATUS_PENDING:
                return getString(DownloadRepository.ERROR_WAITING_WIFI.equals(item.error)
                        ? R.string.download_waiting_wifi : R.string.download_waiting);
            case DownloadItem.STATUS_DOWNLOADING: {
                StringBuilder builder = new StringBuilder(getString(R.string.download_downloading));
                if (item.totalBytes > 0) {
                    int percent = (int) Math.min(100,
                            (item.downloadedBytes * 100) / item.totalBytes);
                    builder.append(separator).append(percent).append('%');
                    builder.append(separator).append(formatBytes(item.downloadedBytes));
                    builder.append(" / ").append(formatBytes(item.totalBytes));
                } else {
                    builder.append(separator).append(formatBytes(item.downloadedBytes));
                }
                long elapsed = Math.max(1, (System.currentTimeMillis() - item.createdAt) / 1000);
                long speed = item.downloadedBytes / elapsed;
                if (speed > 0) {
                    builder.append(separator)
                            .append(getString(R.string.download_speed, formatBytes(speed)));
                    if (item.totalBytes > item.downloadedBytes) {
                        long seconds = (item.totalBytes - item.downloadedBytes) / speed;
                        builder.append(separator)
                                .append(getString(R.string.download_eta,
                                        formatDuration(seconds)));
                    }
                }
                return builder.toString();
            }
            case DownloadItem.STATUS_PAUSED: {
                StringBuilder builder = new StringBuilder(getString(R.string.download_paused));
                if (item.totalBytes > 0) {
                    int percent = (int) Math.min(100,
                            (item.downloadedBytes * 100) / item.totalBytes);
                    builder.append(separator).append(percent).append('%');
                    builder.append(separator).append(formatBytes(item.downloadedBytes));
                    builder.append(" / ").append(formatBytes(item.totalBytes));
                } else {
                    builder.append(separator).append(formatBytes(item.downloadedBytes));
                }
                return builder.toString();
            }
            case DownloadItem.STATUS_COMPLETED:
                return "";
            case DownloadItem.STATUS_CANCELLED:
                return getString(R.string.download_cancelled);
            case DownloadItem.STATUS_FAILED:
            default:
                return getString(R.string.download_failed)
                        + (TextUtils.isEmpty(item.error) ? "" : separator + item.error);
        }
    }

    private void showItemMenu(View anchor, final DownloadItem item) {
        if (anchor == null) {
            return;
        }
        boolean completed = item.status == DownloadItem.STATUS_COMPLETED;
        List<Integer> idList = new ArrayList<Integer>();
        List<KsDialog.MenuAction> actionList = new ArrayList<KsDialog.MenuAction>();
        if (!completed) {
            if (DownloadRepository.ERROR_WAITING_WIFI.equals(item.error)) {
                idList.add(Integer.valueOf(MENU_START_NOW));
                actionList.add(new KsDialog.MenuAction(R.string.download_start_now,
                        R.drawable.ic_play, true).rowHeight(35).fillWidth());
            } else if (item.status == DownloadItem.STATUS_PENDING
                    || item.status == DownloadItem.STATUS_DOWNLOADING) {
                idList.add(Integer.valueOf(MENU_PAUSE));
                actionList.add(new KsDialog.MenuAction(R.string.download_pause,
                        R.drawable.ic_pause, true).rowHeight(35).fillWidth());
                idList.add(Integer.valueOf(MENU_CANCEL));
                actionList.add(new KsDialog.MenuAction(R.string.download_cancel,
                        R.drawable.ic_close, true).rowHeight(35).fillWidth());
            } else if (item.status == DownloadItem.STATUS_PAUSED) {
                idList.add(Integer.valueOf(MENU_RESUME));
                actionList.add(new KsDialog.MenuAction(R.string.download_resume,
                        R.drawable.ic_play, true).rowHeight(35).fillWidth());
                idList.add(Integer.valueOf(MENU_CANCEL));
                actionList.add(new KsDialog.MenuAction(R.string.download_cancel,
                        R.drawable.ic_close, true).rowHeight(35).fillWidth());
            } else if (DownloadRepository.ERROR_AUTH_REQUIRED.equals(item.error)) {
                idList.add(Integer.valueOf(MENU_SIGN_IN));
                actionList.add(new KsDialog.MenuAction(R.string.download_sign_in,
                        R.drawable.ic_menu_open, true).rowHeight(35).fillWidth());
                idList.add(Integer.valueOf(MENU_RETRY));
                actionList.add(new KsDialog.MenuAction(R.string.download_retry,
                        R.drawable.ic_menu_reload, true).rowHeight(35).fillWidth());
            } else {
                idList.add(Integer.valueOf(MENU_RETRY));
                actionList.add(new KsDialog.MenuAction(R.string.download_retry,
                        R.drawable.ic_menu_reload, true).rowHeight(35).fillWidth());
            }
        }
        final boolean hasUrl = !TextUtils.isEmpty(item.url) && !item.url.trim().isEmpty();
        idList.add(Integer.valueOf(MENU_OPEN_WITH));
        actionList.add(new KsDialog.MenuAction(R.string.download_open_with,
                R.drawable.ic_menu_open, completed).rowHeight(35).fillWidth());
        idList.add(Integer.valueOf(MENU_OPEN));
        actionList.add(new KsDialog.MenuAction(R.string.download_open,
                R.drawable.ic_menu_open, completed).rowHeight(35).fillWidth());
        idList.add(Integer.valueOf(MENU_REDOWNLOAD));
        actionList.add(new KsDialog.MenuAction(R.string.download_redownload,
                R.drawable.ic_menu_reload, completed).rowHeight(35).fillWidth());
        idList.add(Integer.valueOf(MENU_FILE_INFO));
        actionList.add(new KsDialog.MenuAction(R.string.download_info,
                R.drawable.ic_info, true).iconOnly());
        idList.add(Integer.valueOf(MENU_RENAME));
        actionList.add(new KsDialog.MenuAction(R.string.download_rename,
                R.drawable.ic_edit, completed).iconOnly());
        idList.add(Integer.valueOf(MENU_SHARE));
        actionList.add(new KsDialog.MenuAction(R.string.download_share,
                R.drawable.ic_menu_share, completed).iconOnly());
        idList.add(Integer.valueOf(MENU_COPY_URL));
        actionList.add(new KsDialog.MenuAction(R.string.download_copy_url,
                R.drawable.ic_menu_copy, hasUrl).iconOnly());
        idList.add(Integer.valueOf(MENU_DELETE));
        actionList.add(new KsDialog.MenuAction(R.string.download_delete,
                R.drawable.ic_delete, true).iconOnly());
        final int[] ids = new int[idList.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = idList.get(i).intValue();
        }
        KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);
        KsDialog.menu(this, 0, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        handleItemAction(item, ids[index]);
                    }
                }, false, buildItemMenuHeader(item), buildItemMenuBody(item));
    }

    private View buildItemMenuHeader(DownloadItem item) {
        View header = LayoutInflater.from(this)
                .inflate(R.layout.item_download_menu_header, null, false);
        ViewHolder holder = new ViewHolder();
        holder.icon = header.findViewById(R.id.downloadIcon);
        holder.name = header.findViewById(R.id.downloadName);
        holder.appInfo = header.findViewById(R.id.downloadAppInfo);
        holder.status = header.findViewById(R.id.downloadStatus);
        holder.sizeTag = header.findViewById(R.id.downloadSizeTag);
        holder.source = header.findViewById(R.id.downloadSource);
        holder.progress = header.findViewById(R.id.downloadProgress);
        bindDownloadDetails(holder, item, true);
        return header;
    }

    private void handleItemAction(final DownloadItem item, int action) {
        switch (action) {
            case MENU_OPEN:
                openItem(item);
                break;
            case MENU_OPEN_WITH:
                openWith(item);
                break;
            case MENU_RENAME:
                renameItem(item);
                break;
            case MENU_SHARE:
                shareItem(item);
                break;
            case MENU_DELETE:
                confirmDelete(item);
                break;
            case MENU_CANCEL:
                repository.cancel(item.id);
                break;
            case MENU_RETRY:
                if (!repository.retry(item.id)) {
                    toast(getString(R.string.download_start_failed));
                }
                break;
            case MENU_PAUSE:
                repository.pause(item.id);
                break;
            case MENU_RESUME:
                if (!repository.resume(item.id)) {
                    toast(getString(R.string.download_start_failed));
                }
                break;
            case MENU_SIGN_IN:
                signIn(item);
                break;
            case MENU_START_NOW:
                if (!repository.startQueued(item.id)) {
                    toast(getString(R.string.download_start_failed));
                }
                break;
            case MENU_FILE_INFO:
                showFileInfo(item);
                break;
            case MENU_COPY_URL:
                copyDownloadUrl(item);
                break;
            case MENU_REDOWNLOAD:
                if (!repository.redownload(item.id)) {
                    toast(getString(R.string.download_start_failed));
                }
                break;
            default:
                break;
        }
    }

    private void signIn(final DownloadItem item) {
        String host = SiteSettingsStore.hostOf(item.url);
        KsDialog.credentials(this,
                getString(R.string.download_sign_in_title, host),
                R.string.dialog_cancel, R.string.download_sign_in,
                R.string.http_auth_username, R.string.http_auth_password,
                new KsDialog.CredentialAction() {
                    @Override
                    public void run(String username, String password) {
                        if (!repository.retryWithAuth(item.id, username, password)) {
                            toast(getString(R.string.download_start_failed));
                        }
                    }
                },
                new KsDialog.Action() {
                    @Override
                    public void run() {
                    }
                });
    }

    private View buildItemMenuBody(final DownloadItem item) {
        if (item.status != DownloadItem.STATUS_COMPLETED
                || !ApkInfoLoader.isPackageFile(item.fileName)) {
            return null;
        }
        final boolean pack = ApkInfoLoader.isMinecraftPack(item.fileName);
        final LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        ApkInfoLoader.Info cached = apkInfoLoader.get(item.id, item.downloadedBytes);
        if (cached != null) {
            populateAppInfoBody(container, item, cached, pack);
            return container;
        }
        apkInfoLoader.load(item, new ApkInfoLoader.Callback() {
            @Override
            public void onLoaded(long itemId, ApkInfoLoader.Info info) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                populateAppInfoBody(container, item, info, pack);
            }
        });
        return container;
    }

    private void populateAppInfoBody(final LinearLayout container, final DownloadItem item,
                                     final ApkInfoLoader.Info info, final boolean pack) {
        if (info == null) {
            addAppInfoFailure(container, pack);
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String digest = repository.sha256(item);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (!TextUtils.isEmpty(digest)) {
                            addAppInfoRow(container, R.string.file_info_sha256, digest);
                        } else if (container.getChildCount() == 0) {
                            addAppInfoFailure(container, pack);
                        }
                    }
                });
            }
        }, "ks-app-info-sha").start();
    }

    private void addAppInfoRow(LinearLayout container, int labelRes, String value) {
        View row = LayoutInflater.from(this).inflate(
                R.layout.item_ks_info_row, container, false);
        TextView label = row.findViewById(R.id.ksInfoLabel);
        TextView valueView = row.findViewById(R.id.ksInfoValue);
        label.setText(labelRes);
        valueView.setText(value);
        container.addView(row);
    }

    private void addAppInfoFailure(LinearLayout container, boolean pack) {
        TextView message = new TextView(this);
        message.setText(pack ? R.string.download_pack_info_failed
                : R.string.download_app_info_failed);
        message.setTextColor(getResources().getColor(R.color.ks_muted));
        message.setTextSize(13f);
        int vertical = dp(8);
        message.setPadding(0, vertical, 0, vertical);
        container.addView(message);
    }

    private void copyDownloadUrl(DownloadItem item) {
        String url = item == null || item.url == null ? "" : item.url;
        if (TextUtils.isEmpty(url.trim())) {
            toast(getString(R.string.download_url_unavailable));
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            toast(getString(R.string.download_url_unavailable));
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", url));
        toast(getString(R.string.url_copied));
    }

    private static String sourceDomain(String rawUrl) {
        if (TextUtils.isEmpty(rawUrl)) {
            return "";
        }
        String value = rawUrl.trim();
        if (value.startsWith("//")) {
            value = "http:" + value;
        } else if (!value.contains("://")) {
            value = "http://" + value;
        }
        String host = null;
        try {
            host = Uri.parse(value).getHost();
        } catch (Exception ignored) {
        }
        if (TextUtils.isEmpty(host)) {
            return "";
        }
        host = host.toLowerCase(Locale.US);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        return host;
    }

    private void showFileInfo(final DownloadItem item) {
        List<String> labels = new ArrayList<String>();
        List<String> values = new ArrayList<String>();
        File file = TextUtils.isEmpty(item.filePath) ? null : new File(item.filePath);
        boolean fileExists = file != null && file.isFile();

        addInfo(labels, values, R.string.file_info_name, item.fileName);

        long size = fileExists ? file.length() : item.downloadedBytes;
        if (size > 0 || item.status == DownloadItem.STATUS_COMPLETED) {
            addInfo(labels, values, R.string.file_info_size, formatSizeWithBytes(size));
        }
        if (item.totalBytes > 0 && item.totalBytes != size) {
            addInfo(labels, values, R.string.file_info_total_size,
                    formatSizeWithBytes(item.totalBytes));
        }

        String mime = "";
        if (fileExists || !TextUtils.isEmpty(item.contentUri)) {
            try {
                mime = mimeTypeFor(item, contentUriFor(item));
            } catch (Exception ignored) {
            }
        }
        if (TextUtils.isEmpty(mime) || "application/octet-stream".equals(mime)) {
            mime = item.mimeType == null ? "" : item.mimeType;
        }
        addInfo(labels, values, R.string.file_info_type, mime);
        addInfo(labels, values, R.string.file_info_path, item.filePath);
        addInfo(labels, values, R.string.file_info_relative_path, item.relativePath);
        addInfo(labels, values, R.string.file_info_uri, item.contentUri);
        if (item.createdAt > 0) {
            addInfo(labels, values, R.string.file_info_downloaded,
                    formatDate(item.createdAt));
        }
        if (fileExists && file.lastModified() > 0) {
            addInfo(labels, values, R.string.file_info_modified,
                    formatDate(file.lastModified()));
        }
        addInfo(labels, values, R.string.file_info_status, statusLabel(item));

        String digest = repository.sha256(item);
        if (!TextUtils.isEmpty(digest)) {
            addInfo(labels, values, R.string.file_info_sha256, digest);
        }

        boolean hasDimensions = false;
        MediaProbe probe = MediaProbe.probe(this, item.filePath, item.contentUri);
        if (probe != null) {
            if (probe.durationUs > 0) {
                long seconds = (probe.durationUs + 500000L) / 1000000L;
                addInfo(labels, values, R.string.file_info_duration,
                        formatDuration(seconds));
            }
            if (probe.width > 0 && probe.height > 0) {
                addInfo(labels, values, R.string.file_info_dimensions,
                        getString(R.string.file_info_dimensions_value,
                                probe.width, probe.height));
                hasDimensions = true;
            }
            addInfo(labels, values, R.string.file_info_video_format, probe.videoMime);
            addInfo(labels, values, R.string.file_info_audio_format, probe.audioMime);
        }
        if (!hasDimensions && isImageFile(item, mime)) {
            int[] dimensions = imageDimensions(item);
            if (dimensions != null) {
                addInfo(labels, values, R.string.file_info_dimensions,
                        getString(R.string.file_info_dimensions_value,
                                dimensions[0], dimensions[1]));
            }
        }

        if (ApkInfoLoader.isPackageFile(item.fileName)) {
            ApkInfoLoader.Info info = apkInfoLoader.get(item.id, item.downloadedBytes);
            if (info != null) {
                boolean pack = ApkInfoLoader.isMinecraftPack(item.fileName);
                addInfo(labels, values,
                        pack ? R.string.file_info_pack_name : R.string.file_info_app_name,
                        info.label);
                addInfo(labels, values, R.string.file_info_package, info.packageName);
                String version = info.versionName == null ? "" : info.versionName.trim();
                if (info.versionCode > 0) {
                    version = TextUtils.isEmpty(version)
                            ? String.valueOf(info.versionCode)
                            : version + " (" + info.versionCode + ")";
                }
                addInfo(labels, values, R.string.file_info_version, version);
            }
        }

        addInfo(labels, values, R.string.file_info_url, item.url);
        if (item.status == DownloadItem.STATUS_FAILED && !TextUtils.isEmpty(item.error)) {
            addInfo(labels, values, R.string.file_info_error, item.error);
        }

        KsDialog.info(this, R.string.file_info_title,
                labels.toArray(new CharSequence[0]),
                values.toArray(new CharSequence[0]));
    }

    private void addInfo(List<String> labels, List<String> values, int labelRes,
                         String value) {
        if (TextUtils.isEmpty(value) || TextUtils.isEmpty(value.trim())) {
            return;
        }
        labels.add(getString(labelRes));
        values.add(value);
    }

    private String formatSizeWithBytes(long bytes) {
        return getString(R.string.file_info_size_value, formatBytes(bytes),
                String.format(Locale.US, "%,d", bytes));
    }

    private static boolean isImageFile(DownloadItem item, String mime) {
        if (mime != null && mime.toLowerCase(Locale.US).startsWith("image/")) {
            return true;
        }
        String name = item.fileName == null ? "" : item.fileName.toLowerCase(Locale.US);
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot) : "";
        return ".jpg".equals(extension) || ".jpeg".equals(extension)
                || ".png".equals(extension) || ".gif".equals(extension)
                || ".webp".equals(extension) || ".bmp".equals(extension)
                || ".heic".equals(extension) || ".heif".equals(extension)
                || ".avif".equals(extension);
    }

    private int[] imageDimensions(DownloadItem item) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        if (!TextUtils.isEmpty(item.filePath)) {
            BitmapFactory.decodeFile(item.filePath, options);
            if (options.outWidth > 0 && options.outHeight > 0) {
                return new int[]{options.outWidth, options.outHeight};
            }
        }
        if (!TextUtils.isEmpty(item.contentUri)) {
            InputStream input = null;
            try {
                input = getContentResolver().openInputStream(Uri.parse(item.contentUri));
                if (input != null) {
                    BitmapFactory.Options streamOptions = new BitmapFactory.Options();
                    streamOptions.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(input, null, streamOptions);
                    if (streamOptions.outWidth > 0 && streamOptions.outHeight > 0) {
                        return new int[]{streamOptions.outWidth, streamOptions.outHeight};
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (input != null) {
                    try {
                        input.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return null;
    }

    private void openItem(DownloadItem item) {
        if (!repository.isFileAvailable(item)) {
            toast(getString(R.string.download_file_missing));
            return;
        }
        Uri uri = contentUriFor(item);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeTypeFor(item, uri));
        intent.setClipData(ClipData.newRawUri(item.fileName, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (Exception exception) {
            toast(getString(R.string.download_no_app));
        }
    }

    private void openWith(final DownloadItem item) {
        if (!repository.isFileAvailable(item)) {
            toast(getString(R.string.download_file_missing));
            return;
        }
        AppPickerDialog.show(this, item.fileName, new AppPickerDialog.Listener() {
            @Override
            public void onAppSelected(ApplicationInfo app) {
                openWithApp(item, app);
            }
        });
    }

    private void openWithApp(DownloadItem item, ApplicationInfo app) {
        if (app == null || TextUtils.isEmpty(app.packageName)) {
            toast(getString(R.string.download_no_app));
            return;
        }
        if (!repository.isFileAvailable(item)) {
            toast(getString(R.string.download_file_missing));
            return;
        }
        Uri uri = contentUriFor(item);
        String mime = ApkInfoLoader.isMinecraftPack(item.fileName)
                ? "application/octet-stream" : mimeTypeFor(item, uri);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mime);
        intent.setPackage(app.packageName);
        intent.setClipData(ClipData.newRawUri(item.fileName, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        PackageManager manager = getPackageManager();
        Intent launch = manager.getLaunchIntentForPackage(app.packageName);
        if (launch == null) {
            toast(getString(R.string.download_no_app));
            return;
        }
        launch.setClipData(ClipData.newRawUri(item.fileName, uri));
        launch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(launch);
            CharSequence label = app.loadLabel(manager);
            String name = label == null ? app.packageName : label.toString();
            toast(getString(R.string.download_open_with_unsupported, name));
        } catch (Exception exception) {
            toast(getString(R.string.download_no_app));
        }
    }

    private void shareItem(DownloadItem item) {
        if (!repository.isFileAvailable(item)) {
            toast(getString(R.string.download_file_missing));
            return;
        }
        Uri uri = contentUriFor(item);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeTypeFor(item, uri));
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri(item.fileName, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.download_share_chooser)));
        } catch (Exception exception) {
            toast(getString(R.string.download_no_app));
        }
    }

    private void renameItem(final DownloadItem item) {
        KsDialog.input(this, R.string.download_rename_title, item.fileName, 0,
                R.string.download_rename, InputType.TYPE_CLASS_TEXT,
                new KsDialog.TextAction() {
                    @Override
                    public boolean onSubmit(String value) {
                        String name = value.trim();
                        if (!repository.rename(item.id, name)) {
                            toast(getString(R.string.download_rename_failed));
                        }
                        return true;
                    }
                });
    }

    private Uri contentUriFor(DownloadItem item) {
        Uri fileUri = null;
        if (!TextUtils.isEmpty(item.filePath)) {
            File file = new File(item.filePath);
            if (file.isFile()) {
                fileUri = DownloadFileProvider.getUriForFile(this, file);
            }
        }
        if (ApkInfoLoader.isMinecraftPack(item.fileName) && fileUri != null) {
            return fileUri;
        }
        if (!TextUtils.isEmpty(item.contentUri)) {
            try {
                return Uri.parse(item.contentUri);
            } catch (Exception ignored) {
            }
        }
        return fileUri != null ? fileUri
                : DownloadFileProvider.getUriForFile(this, new File(item.filePath));
    }

    private String mimeTypeFor(DownloadItem item, Uri uri) {
        String type = getContentResolver().getType(uri);
        if (!TextUtils.isEmpty(type) && !"application/octet-stream".equals(type)) {
            return type;
        }
        int dot = item.fileName == null ? -1 : item.fileName.lastIndexOf('.');
        if (dot > 0 && dot < item.fileName.length() - 1) {
            String inferred = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    item.fileName.substring(dot + 1).toLowerCase(Locale.US));
            if (!TextUtils.isEmpty(inferred)) {
                return inferred;
            }
        }
        return TextUtils.isEmpty(item.mimeType) ? "application/octet-stream" : item.mimeType;
    }

    private void confirmDelete(final DownloadItem item) {
        KsDialog.confirmDanger(this, R.string.download_delete_title,
                getString(R.string.download_delete_message, item.fileName),
                R.string.download_cancel, R.string.download_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        repository.delete(item.id);
                    }
                });
    }

    private void toast(String message) {
        KsToast.show(this, message);
    }

    private static String formatDuration(long seconds) {
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "m " + (seconds % 60) + "s";
        }
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes / 1024.0;
        if (value < 1024.0) {
            return String.format(Locale.US, "%.1f KB", value);
        }
        value /= 1024.0;
        if (value < 1024.0) {
            return String.format(Locale.US, "%.1f MB", value);
        }
        value /= 1024.0;
        return String.format(Locale.US, "%.2f GB", value);
    }

    private static String formatDate(long time) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(time));
    }

    private static int mediaKind(DownloadItem item) {
        String mime = item.mimeType == null ? "" : item.mimeType.toLowerCase(Locale.US);
        if (mime.startsWith("video/")) {
            return 1;
        }
        if (mime.startsWith("audio/")) {
            return 2;
        }
        String name = item.fileName == null ? "" : item.fileName.toLowerCase(Locale.US);
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot) : "";
        if (".mp4".equals(extension) || ".m4v".equals(extension)
                || ".webm".equals(extension) || ".mov".equals(extension)
                || ".mkv".equals(extension) || ".flv".equals(extension)
                || ".avi".equals(extension) || ".ogv".equals(extension)
                || ".3gp".equals(extension) || ".mpg".equals(extension)
                || ".mpeg".equals(extension)) {
            return 1;
        }
        if (".mp3".equals(extension) || ".m4a".equals(extension)
                || ".aac".equals(extension) || ".ogg".equals(extension)
                || ".opus".equals(extension) || ".wav".equals(extension)
                || ".flac".equals(extension)) {
            return 2;
        }
        return 0;
    }

    private void bindDownloadIcon(final ViewHolder holder, final DownloadItem item,
                                  final boolean includePackage) {
        final String tag = item.id + ":" + item.downloadedBytes;
        holder.icon.setTag(tag);
        holder.appInfo.setText("");
        holder.appInfo.setVisibility(View.GONE);
        bindFileIcon(holder, item);
        if (item.status != DownloadItem.STATUS_COMPLETED) {
            return;
        }
        if (ApkInfoLoader.isPackageFile(item.fileName)) {
            ApkInfoLoader.Info cached = apkInfoLoader.get(item.id, item.downloadedBytes);
            if (cached != null) {
                applyApkInfo(holder, cached, includePackage);
                return;
            }
            apkInfoLoader.load(item, new ApkInfoLoader.Callback() {
                @Override
                public void onLoaded(long itemId, ApkInfoLoader.Info info) {
                    if (info != null && tag.equals(holder.icon.getTag())) {
                        applyApkInfo(holder, info, includePackage);
                    }
                }
            });
            return;
        }
        if (!MediaThumbnailLoader.isThumbnailFile(item)) {
            return;
        }
        Bitmap thumbnail = thumbnailLoader.get(item.id, item.downloadedBytes);
        if (thumbnail != null) {
            applyArtwork(holder, thumbnail);
            return;
        }
        thumbnailLoader.load(item, new MediaThumbnailLoader.Callback() {
            @Override
            public void onLoaded(long itemId, Bitmap bitmap) {
                if (bitmap != null && tag.equals(holder.icon.getTag())) {
                    applyArtwork(holder, bitmap);
                }
            }
        });
    }

    private void bindDownloadDetails(ViewHolder holder, DownloadItem item,
                                     boolean includePackage) {
        bindDownloadIcon(holder, item, includePackage);
        holder.name.setText(item.fileName);
        String statusText = statusLine(item);
        if (TextUtils.isEmpty(statusText)) {
            holder.status.setText("");
            holder.status.setVisibility(View.GONE);
        } else {
            holder.status.setText(statusText);
            holder.status.setVisibility(View.VISIBLE);
            holder.status.setTextColor(item.status == DownloadItem.STATUS_FAILED
                    ? getResources().getColor(R.color.ks_text)
                    : getResources().getColor(R.color.ks_muted));
        }
        if (item.status == DownloadItem.STATUS_COMPLETED) {
            holder.sizeTag.setText(formatBytes(item.downloadedBytes));
            holder.sizeTag.setVisibility(View.VISIBLE);
            if (holder.appInfo.getVisibility() == View.GONE) {
                holder.appInfo.setVisibility(View.VISIBLE);
            }
        } else {
            holder.sizeTag.setVisibility(View.GONE);
        }
        String source = sourceDomain(item.url);
        if (TextUtils.isEmpty(source)) {
            holder.source.setVisibility(View.GONE);
        } else {
            holder.source.setText(source);
            holder.source.setVisibility(View.VISIBLE);
        }

        if (item.status == DownloadItem.STATUS_PENDING
                || item.status == DownloadItem.STATUS_DOWNLOADING
                || item.status == DownloadItem.STATUS_PAUSED) {
            holder.progress.setVisibility(View.VISIBLE);
            if (item.totalBytes > 0) {
                holder.progress.setIndeterminate(false);
                holder.progress.setMax(100);
                int percent = (int) Math.min(100,
                        (item.downloadedBytes * 100) / item.totalBytes);
                holder.progress.setProgress(percent);
            } else {
                holder.progress.setIndeterminate(item.status == DownloadItem.STATUS_DOWNLOADING);
                holder.progress.setProgress(0);
            }
        } else {
            holder.progress.setVisibility(View.GONE);
        }
    }

    private void bindFileIcon(ViewHolder holder, DownloadItem item) {
        holder.icon.setArtwork(false);
        holder.icon.setBackground(null);
        holder.icon.setPadding(iconPadding, iconPadding, iconPadding, iconPadding);
        holder.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int kind = mediaKind(item);
        if (kind == 2) {
            holder.icon.setImageResource(R.drawable.ic_volume_up);
            holder.icon.setColorFilter(getResources().getColor(R.color.ks_accent));
        } else if (kind == 1) {
            holder.icon.setImageResource(R.drawable.ic_video_download);
            holder.icon.setColorFilter(getResources().getColor(R.color.ks_accent));
        } else {
            holder.icon.setImageResource(R.drawable.ic_file_download);
            holder.icon.setColorFilter(getResources().getColor(R.color.ks_text));
        }
    }

    private void applyApkInfo(ViewHolder holder, ApkInfoLoader.Info info,
                              boolean includePackage) {
        if (info.icon != null) {
            applyArtwork(holder, info.icon);
        }
        String line = apkInfoLine(info, includePackage);
        if (!TextUtils.isEmpty(line)) {
            holder.appInfo.setText(line);
            holder.appInfo.setVisibility(View.VISIBLE);
        }
    }

    private void applyArtwork(ViewHolder holder, Bitmap bitmap) {
        holder.icon.setColorFilter(null);
        holder.icon.setArtwork(true);
        holder.icon.setBackground(null);
        holder.icon.setPadding(0, 0, 0, 0);
        holder.icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        holder.icon.setImageBitmap(bitmap);
    }

    private String apkInfoLine(ApkInfoLoader.Info info, boolean includePackage) {
        if (info == null) {
            return "";
        }
        String label = info.label == null ? "" : info.label.trim();
        String version = info.versionName == null ? "" : info.versionName.trim();
        if (!includePackage) {
            if (!TextUtils.isEmpty(label) && !TextUtils.isEmpty(version)) {
                return getString(R.string.download_app_info, label, version);
            }
            return TextUtils.isEmpty(label) ? version : label;
        }
        StringBuilder builder = new StringBuilder();
        appendApkInfoPart(builder, label);
        appendApkInfoPart(builder, version);
        appendApkInfoPart(builder, info.packageName == null ? "" : info.packageName.trim());
        return builder.toString();
    }

    private static void appendApkInfoPart(StringBuilder builder, String value) {
        if (TextUtils.isEmpty(value)) {
            return;
        }
        if (builder.length() > 0) {
            builder.append(" \u00B7 ");
        }
        builder.append(value);
    }

    private class DownloadAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public DownloadItem getItem(int position) {
            Row row = rows.get(position);
            return row.type == ROW_DOWNLOAD ? row.item : null;
        }

        @Override
        public long getItemId(int position) {
            Row row = rows.get(position);
            return row.type == ROW_DOWNLOAD ? row.item.id : -1L;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public boolean isEnabled(int position) {
            return rows.get(position).type == ROW_DOWNLOAD;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = rows.get(position);
            if (row.type == ROW_SECTION) {
                SectionHolder sectionHolder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(DownloadsActivity.this)
                            .inflate(R.layout.item_download_section, parent, false);
                    sectionHolder = new SectionHolder();
                    sectionHolder.label = convertView.findViewById(R.id.downloadSectionLabel);
                    convertView.setTag(sectionHolder);
                } else {
                    sectionHolder = (SectionHolder) convertView.getTag();
                }
                sectionHolder.label.setText(row.label);
                return convertView;
            }

            ViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(DownloadsActivity.this)
                        .inflate(R.layout.item_download, parent, false);
                holder = new ViewHolder();
                holder.icon = convertView.findViewById(R.id.downloadIcon);
                holder.name = convertView.findViewById(R.id.downloadName);
                holder.appInfo = convertView.findViewById(R.id.downloadAppInfo);
                holder.status = convertView.findViewById(R.id.downloadStatus);
                holder.sizeTag = convertView.findViewById(R.id.downloadSizeTag);
                holder.source = convertView.findViewById(R.id.downloadSource);
                holder.progress = convertView.findViewById(R.id.downloadProgress);
                holder.more = convertView.findViewById(R.id.downloadMore);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            final DownloadItem item = row.item;
            InnerPageStyler.setBackgroundResource(DownloadsActivity.this, convertView,
                    selectionMode && selected.contains(Long.valueOf(item.id))
                            ? R.drawable.bg_choice_card_selected
                            : R.drawable.bg_settings_row_accent);
            bindDownloadDetails(holder, item, false);

            holder.more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showItemMenu(view, item);
                }
            });
            convertView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (item.status == DownloadItem.STATUS_COMPLETED) {
                        openItem(item);
                    } else if (item.status == DownloadItem.STATUS_FAILED
                            || item.status == DownloadItem.STATUS_CANCELLED
                            || item.status == DownloadItem.STATUS_PAUSED) {
                        showItemMenu(view.findViewById(R.id.downloadMore), item);
                    }
                }
            });
            return convertView;
        }
    }

    private static class ViewHolder {
        OctagonIconView icon;
        TextView name;
        TextView appInfo;
        TextView status;
        TextView sizeTag;
        TextView source;
        ProgressBar progress;
        ImageButton more;
    }

    private static class SectionHolder {
        TextView label;
    }

    private static class Row {
        final int type;
        final String label;
        final DownloadItem item;

        private Row(int type, String label, DownloadItem item) {
            this.type = type;
            this.label = label;
            this.item = item;
        }

        static Row section(String label) {
            return new Row(ROW_SECTION, label, null);
        }

        static Row download(DownloadItem item) {
            return new Row(ROW_DOWNLOAD, null, item);
        }
    }
}
