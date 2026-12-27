package com.ks.android.portal;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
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
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class HistoryActivity extends Activity {
    private static final int FILTER_ALL = 1;
    private static final int FILTER_TODAY = 2;
    private static final int FILTER_7_DAYS = 3;
    private static final int FILTER_30_DAYS = 4;

    private static final int MENU_DELETE_HISTORY = 100;
    private static final int MENU_ADD_BOOKMARK = 101;
    private static final int MENU_REMOVE_ENTRY = 102;
    private static final int MENU_EXPORT_CSV = 104;
    private static final int MENU_EXPORT_JSON = 105;
    private static final int MENU_DELETE_FILTERED = 106;
    private static final int MENU_COPY_URL = 107;
    private static final int MENU_SHARE_ENTRY = 108;
    private static final int MENU_OPEN_TAB = 109;
    private static final int MENU_OPEN_PRIVATE_TAB = 110;

    private static final int REQUEST_EXPORT_CSV = 4201;
    private static final int REQUEST_EXPORT_JSON = 4202;

    private static final int TYPE_SECTION = 0;
    private static final int TYPE_ENTRY = 1;

    private HistoryRepository repository;
    private ListView listView;
    private View emptyView;
    private View titleBox;
    private View searchBox;
    private ImageButton searchButton;
    private EditText search;
    private boolean searchOpen;
    private TextView subtitleView;
    private ImageButton filterButton;
    private ImageButton moreButton;
    private HistoryAdapter adapter;
    private FaviconLoader faviconLoader;
    private DateFormat dateFormat;
    private DateFormat timeFormat;
    private final List<Row> rows = new ArrayList<Row>();
    private final Set<String> selected = new HashSet<String>();
    private boolean selectionMode;
    private View selectionBar;
    private TextView selectionCount;
    private String query = "";
    private int filter = FILTER_ALL;
    private String pendingExport;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);

        repository = HistoryRepository.getInstance(this);
        faviconLoader = new FaviconLoader();
        dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM);
        timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT);

        listView = findViewById(R.id.historyList);
        emptyView = findViewById(R.id.historyEmpty);
        titleBox = findViewById(R.id.historyTitleBox);
        searchBox = findViewById(R.id.historySearchBox);
        searchButton = findViewById(R.id.historySearchButton);
        search = findViewById(R.id.historySearch);
        subtitleView = findViewById(R.id.historySubtitle);
        filterButton = findViewById(R.id.historyFilterButton);
        moreButton = findViewById(R.id.historyMore);
        ImageButton back = findViewById(R.id.historyBack);
        selectionBar = findViewById(R.id.historySelectionBar);
        selectionCount = findViewById(R.id.historySelectionCount);
        View selectAll = findViewById(R.id.historySelectAll);
        View deleteSelected = findViewById(R.id.historyDeleteSelected);
        View closeSelection = findViewById(R.id.historySelectionClose);

        adapter = new HistoryAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= rows.size()) {
                    return;
                }
                Row row = rows.get(position);
                if (row.type != TYPE_ENTRY) {
                    return;
                }
                if (selectionMode) {
                    toggleEntrySelection(row.entry);
                } else {
                    openEntry(row.entry);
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
                if (row.type != TYPE_ENTRY) {
                    return false;
                }
                if (!selectionMode) {
                    selectionMode = true;
                    selectionBar.setVisibility(View.VISIBLE);
                }
                toggleEntrySelection(row.entry);
                return true;
            }
        });

        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        filterButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showFilterMenu();
            }
        });
        moreButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showHistoryMenu();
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
        selectAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                toggleSelectAll();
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
                ? R.string.shortcut_search : R.string.history_search_hint);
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
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_HOME);
        refreshList();
    }

    @Override
    protected void onDestroy() {
        faviconLoader.shutdownNow();
        super.onDestroy();
    }

    private void refreshList() {
        List<HistoryEntry> entries = repository.getEntries();
        String needle = query.toLowerCase(Locale.US);
        long todayStart = startOfDay(System.currentTimeMillis());
        long yesterdayStart = shiftDay(todayStart, -1);
        long previousBucket = Long.MIN_VALUE;
        rows.clear();
        Set<String> availableKeys = new HashSet<String>();
        for (HistoryEntry entry : entries) {
            if (!matchesFilter(entry) || !matchesQuery(entry, needle)) {
                continue;
            }
            availableKeys.add(entryKey(entry));
            long bucket = startOfDay(entry.visitedAt);
            if (bucket != previousBucket) {
                rows.add(Row.header(sectionLabelFor(bucket, todayStart, yesterdayStart)));
                previousBucket = bucket;
            }
            rows.add(Row.entry(entry));
        }
        if (selectionMode) {
            selected.retainAll(availableKeys);
            if (selected.isEmpty()) {
                selectionMode = false;
            }
        }
        adapter.notifyDataSetChanged();
        updateSelectionBar();
        if (subtitleView != null) {
            int count = availableKeys.size();
            subtitleView.setText(getResources().getQuantityString(R.plurals.history_summary,
                    count, count));
        }
    }

    private static String entryKey(HistoryEntry entry) {
        return entry.url + "\n" + entry.visitedAt;
    }

    private void toggleEntrySelection(HistoryEntry entry) {
        String key = entryKey(entry);
        if (!selected.remove(key)) {
            selected.add(key);
        }
        if (selected.isEmpty()) {
            endSelection();
            return;
        }
        refreshList();
    }

    private void toggleSelectAll() {
        List<HistoryEntry> entries = visibleEntries();
        if (entries.isEmpty()) {
            return;
        }
        boolean allSelected = true;
        for (HistoryEntry entry : entries) {
            if (!selected.contains(entryKey(entry))) {
                allSelected = false;
                break;
            }
        }
        selected.clear();
        if (!allSelected) {
            for (HistoryEntry entry : entries) {
                selected.add(entryKey(entry));
            }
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
            selectionCount.setText(getString(R.string.history_selected_count,
                    selected.size()));
        }
    }

    private void confirmDeleteSelected() {
        final List<HistoryEntry> entries = new ArrayList<HistoryEntry>();
        for (HistoryEntry entry : repository.getEntries()) {
            if (selected.contains(entryKey(entry))) {
                entries.add(entry);
            }
        }
        if (entries.isEmpty()) {
            endSelection();
            return;
        }
        int count = entries.size();
        KsDialog.confirmDanger(this, R.string.history_delete_selected_title,
                getResources().getQuantityString(R.plurals.history_delete_selected_message,
                        count, count),
                R.string.history_cancel, R.string.history_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        repository.removeAll(entries);
                        endSelection();
                        KsToast.show(HistoryActivity.this, R.string.history_deleted);
                    }
                });
    }

    private boolean matchesFilter(HistoryEntry entry) {
        if (filter == FILTER_ALL) {
            return true;
        }
        long todayStart = startOfDay(System.currentTimeMillis());
        if (filter == FILTER_TODAY) {
            return entry.visitedAt >= todayStart;
        }
        int days = filter == FILTER_7_DAYS ? 7 : 30;
        return entry.visitedAt >= shiftDay(todayStart, -(days - 1));
    }

    private static boolean matchesQuery(HistoryEntry entry, String needle) {
        if (needle.isEmpty()) {
            return true;
        }
        return contains(entry.name, needle) || contains(entry.url, needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.US).contains(needle);
    }

    private String sectionLabelFor(long bucket, long todayStart, long yesterdayStart) {
        if (bucket == todayStart) {
            return getString(R.string.history_today);
        }
        if (bucket == yesterdayStart) {
            return getString(R.string.history_yesterday);
        }
        return dateFormat.format(new Date(bucket));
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

    private void showFilterMenu() {
        final int[] ids = {FILTER_ALL, FILTER_TODAY, FILTER_7_DAYS, FILTER_30_DAYS};
        int[] labels = {R.string.history_filter_all, R.string.history_filter_today,
                R.string.history_filter_7_days, R.string.history_filter_30_days};
        int[] icons = {R.drawable.ic_history, R.drawable.ic_calendar,
                R.drawable.ic_calendar, R.drawable.ic_calendar};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true)
                    .rowHeight(35).fillWidth()
                    .checked(i == filter - 1);
        }
        KsDialog.menu(this, R.string.history_filter, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        filter = ids[index];
                        refreshList();
                    }
                });
    }

    private void showHistoryMenu() {
        final int[] ids = {MENU_EXPORT_CSV, MENU_EXPORT_JSON, MENU_DELETE_FILTERED,
                MENU_DELETE_HISTORY};
        int[] labels = {R.string.history_export_csv, R.string.history_export_json,
                R.string.history_delete_filtered, R.string.history_delete_all};
        int[] icons = {R.drawable.ic_file_download, R.drawable.ic_file_download,
                R.drawable.ic_delete, R.drawable.ic_delete};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true)
                    .rowHeight(35).fillWidth();
            if (ids[i] == MENU_DELETE_FILTERED || ids[i] == MENU_DELETE_HISTORY) {
                actions[i].destructive();
            }
        }
        KsDialog.menu(this, R.string.history_options, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        switch (ids[index]) {
                            case MENU_EXPORT_CSV:
                                exportHistory(true);
                                break;
                            case MENU_EXPORT_JSON:
                                exportHistory(false);
                                break;
                            case MENU_DELETE_FILTERED:
                                confirmDeleteFiltered();
                                break;
                            case MENU_DELETE_HISTORY:
                                confirmDeleteHistory();
                                break;
                            default:
                                break;
                        }
                    }
                }, false, null, null);
    }

    private List<HistoryEntry> visibleEntries() {
        List<HistoryEntry> result = new ArrayList<HistoryEntry>();
        String needle = query.toLowerCase(Locale.US);
        for (HistoryEntry entry : repository.getEntries()) {
            if (matchesFilter(entry) && matchesQuery(entry, needle)) {
                result.add(entry);
            }
        }
        return result;
    }

    private void exportHistory(boolean csv) {
        List<HistoryEntry> entries = visibleEntries();
        if (entries.isEmpty()) {
            KsToast.show(this, R.string.history_export_empty);
            return;
        }
        StringBuilder builder = new StringBuilder();
        if (csv) {
            builder.append("title,url,visited\n");
            for (HistoryEntry entry : entries) {
                builder.append(csvValue(entry.name)).append(',')
                        .append(csvValue(entry.url)).append(',')
                        .append(entry.visitedAt).append('\n');
            }
        } else {
            builder.append('[');
            for (int i = 0; i < entries.size(); i++) {
                HistoryEntry entry = entries.get(i);
                if (i > 0) {
                    builder.append(',');
                }
                builder.append("{\"name\":").append(jsonValue(entry.name))
                        .append(",\"url\":").append(jsonValue(entry.url))
                        .append(",\"time\":").append(entry.visitedAt).append('}');
            }
            builder.append(']');
        }
        pendingExport = builder.toString();
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(csv ? "text/csv" : "application/json");
            intent.putExtra(Intent.EXTRA_TITLE, csv ? "history.csv" : "history.json");
            startActivityForResult(intent, csv ? REQUEST_EXPORT_CSV : REQUEST_EXPORT_JSON);
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.history_export_failed);
        }
    }

    private void confirmDeleteFiltered() {
        final List<HistoryEntry> entries = visibleEntries();
        if (entries.isEmpty()) {
            return;
        }
        KsDialog.confirmDanger(this, R.string.history_delete_filtered,
                getString(R.string.history_delete_filtered_message, entries.size()),
                R.string.history_cancel, R.string.history_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        repository.removeAll(entries);
                        refreshList();
                        KsToast.show(HistoryActivity.this, R.string.history_deleted);
                    }
                });
    }

    private static String csvValue(String value) {
        String safe = value == null ? "" : value;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    private static String jsonValue(String value) {
        String safe = value == null ? "" : value.replace("\\", "\\\\")
                .replace("\"", "\\\"").replace("\n", "\\n");
        return "\"" + safe + "\"";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null
                || (requestCode != REQUEST_EXPORT_CSV && requestCode != REQUEST_EXPORT_JSON)) {
            return;
        }
        java.io.OutputStream output = null;
        try {
            output = getContentResolver().openOutputStream(data.getData(), "wt");
            if (output == null || pendingExport == null) {
                KsToast.show(this, R.string.history_export_failed);
                return;
            }
            output.write(pendingExport.getBytes("UTF-8"));
            output.flush();
            KsToast.show(this, R.string.history_exported);
        } catch (Exception exception) {
            KsToast.show(this, R.string.history_export_failed);
        } finally {
            pendingExport = null;
            if (output != null) {
                try {
                    output.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void confirmDeleteHistory() {
        KsDialog.confirmDanger(this, R.string.history_delete_all_title,
                getString(R.string.history_delete_all_message),
                R.string.history_cancel, R.string.history_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        repository.clear();
                        RecentsStore.clear(HistoryActivity.this);
                        refreshList();
                        KsToast.show(HistoryActivity.this, R.string.history_deleted);
                    }
                });
    }

    private void showEntryMenu(View anchor, final HistoryEntry entry) {
        final int[] ids = {MENU_OPEN_TAB, MENU_OPEN_PRIVATE_TAB, MENU_ADD_BOOKMARK,
                MENU_COPY_URL, MENU_SHARE_ENTRY, MENU_REMOVE_ENTRY};
        int[] labels = {R.string.history_open_tab, R.string.context_open_private,
                R.string.history_add_bookmark, R.string.action_copy,
                R.string.action_share, R.string.history_delete_entry};
        int[] icons = {R.drawable.ic_menu_open, R.drawable.ic_shield,
                R.drawable.ic_bookmark, R.drawable.ic_menu_copy,
                R.drawable.ic_menu_share, R.drawable.ic_delete};
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[labels.length];
        for (int i = 0; i < labels.length; i++) {
            if (ids[i] == MENU_OPEN_TAB || ids[i] == MENU_OPEN_PRIVATE_TAB) {
                actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true)
                        .rowHeight(35).fillWidth();
            } else {
                actions[i] = new KsDialog.MenuAction(labels[i], icons[i], true).iconOnly();
                if (ids[i] == MENU_REMOVE_ENTRY) {
                    actions[i].destructive();
                }
            }
        }
        KsDialog.menu(this, 0, ids, actions, new KsDialog.ChoiceAction() {
            @Override
            public void run(int index) {
                if (ids[index] == MENU_OPEN_TAB) {
                    openEntry(entry, true, false);
                } else if (ids[index] == MENU_OPEN_PRIVATE_TAB) {
                    openEntry(entry, false, true);
                } else if (ids[index] == MENU_ADD_BOOKMARK) {
                    addBookmark(entry.name, entry.url);
                } else if (ids[index] == MENU_COPY_URL) {
                    copyEntryUrl(entry);
                } else if (ids[index] == MENU_SHARE_ENTRY) {
                    shareEntry(entry);
                } else if (ids[index] == MENU_REMOVE_ENTRY) {
                    repository.remove(entry);
                    refreshList();
                }
            }
        }, false, buildEntryMenuHeader(entry), null);
    }

    private View buildEntryMenuHeader(HistoryEntry entry) {
        View header = LayoutInflater.from(this)
                .inflate(R.layout.item_menu_header, null, false);
        OctagonIconView icon = header.findViewById(R.id.menuHeaderIcon);
        Bitmap favicon = faviconLoader.get(groupHost(entry.url));
        if (favicon != null) {
            icon.setArtwork(true);
            icon.setImageBitmap(favicon);
        } else {
            icon.setArtwork(false);
            icon.setImageResource(R.drawable.ic_globe);
        }
        TextView title = header.findViewById(R.id.menuHeaderTitle);
        TextView subtitle = header.findViewById(R.id.menuHeaderSubtitle);
        TextView detail = header.findViewById(R.id.menuHeaderDetail);
        title.setText(entry.name);
        subtitle.setText(entry.url);
        subtitle.setVisibility(View.VISIBLE);
        Date visited = new Date(entry.visitedAt);
        detail.setText(getString(R.string.history_visited_at,
                dateFormat.format(visited) + " " + timeFormat.format(visited)));
        detail.setVisibility(View.VISIBLE);
        return header;
    }

    private void copyEntryUrl(HistoryEntry entry) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", entry.url));
        KsToast.show(this, R.string.url_copied);
    }

    private void shareEntry(HistoryEntry entry) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, entry.url);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_chooser)));
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.no_app_found);
        }
    }

    private void addBookmark(String name, String url) {
        int result = BookmarkRepository.add(this, name, url);
        int message;
        if (result == BookmarkRepository.ADDED) {
            message = R.string.tabs_bookmark_added;
        } else if (result == BookmarkRepository.EXISTS) {
            message = R.string.tabs_bookmark_exists;
        } else {
            message = R.string.tabs_bookmark_failed;
        }
        KsToast.show(this, message);
    }

    private void openEntry(HistoryEntry entry) {
        openEntry(entry, false, false);
    }

    private void openEntry(HistoryEntry entry, boolean newTab, boolean privateTab) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_OPEN_URL, entry.url);
        if (privateTab) {
            intent.putExtra(MainActivity.EXTRA_OPEN_PRIVATE, true);
        } else if (newTab) {
            intent.putExtra(MainActivity.EXTRA_OPEN_NEW_TAB, true);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private static String initialFor(String name) {
        String[] parts = String.valueOf(name == null ? "" : name).trim().split("\\s+");
        if (parts.length > 1 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.US);
        }
        String value = parts.length > 0 ? parts[0] : "";
        if (value.isEmpty()) {
            return "?";
        }
        return value.substring(0, Math.min(2, value.length())).toUpperCase(Locale.US);
    }

    private static String hostOf(String url) {
        String host = Uri.parse(url).getHost();
        return host == null ? "" : host;
    }

    private static String groupHost(String url) {
        String host = hostOf(url).toLowerCase(Locale.US);
        while (host.startsWith("www.") || host.startsWith("m.") || host.startsWith("mobile.")) {
            host = host.substring(host.indexOf('.') + 1);
        }
        return host;
    }

    private static String displayHost(String url) {
        String host = groupHost(url);
        return host.isEmpty() ? url : host;
    }

    private class HistoryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Row getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            Row row = rows.get(position);
            return row.type == TYPE_ENTRY ? position : -1L;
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
            return rows.get(position).type != TYPE_SECTION;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = getItem(position);
            if (row.type == TYPE_SECTION) {
                SectionHolder holder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(HistoryActivity.this)
                            .inflate(R.layout.item_history_section, parent, false);
                    holder = new SectionHolder();
                    holder.label = convertView.findViewById(R.id.historySectionLabel);
                    convertView.setTag(holder);
                } else {
                    holder = (SectionHolder) convertView.getTag();
                }
                holder.label.setText(row.label);
                return convertView;
            }

            ItemHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(HistoryActivity.this)
                        .inflate(R.layout.item_history_entry, parent, false);
                holder = new ItemHolder();
                holder.icon = convertView.findViewById(R.id.historyEntryFavicon);
                holder.initial = convertView.findViewById(R.id.historyEntryInitial);
                holder.name = convertView.findViewById(R.id.historyName);
                holder.url = convertView.findViewById(R.id.historyUrl);
                holder.time = convertView.findViewById(R.id.historyEntryTime);
                holder.more = convertView.findViewById(R.id.historyMore);
                convertView.setTag(holder);
            } else {
                holder = (ItemHolder) convertView.getTag();
            }

            final HistoryEntry entry = row.entry;
            boolean entrySelected = selectionMode && selected.contains(entryKey(entry));
            InnerPageStyler.setBackgroundResource(HistoryActivity.this, convertView,
                    entrySelected
                            ? R.drawable.bg_choice_card_selected
                            : R.drawable.bg_settings_row_accent);
            holder.name.setText(entry.name);
            holder.url.setText(displayHost(entry.url));
            holder.time.setText(getString(R.string.history_visited_at,
                    timeFormat.format(new Date(entry.visitedAt))));
            holder.more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showEntryMenu(view, entry);
                }
            });
            bindFavicon(holder.icon, holder.initial, groupHost(entry.url), entry.name);
            return convertView;
        }
    }

    private void bindFavicon(final ImageView icon, final TextView initial,
                             final String host, String name) {
        icon.setTag(host);
        icon.setImageDrawable(null);
        initial.setText(initialFor(name));
        initial.setVisibility(View.VISIBLE);
        if (host == null || host.isEmpty()) {
            return;
        }
        Bitmap cached = faviconLoader.get(host);
        if (cached != null) {
            icon.setImageBitmap(cached);
            initial.setVisibility(View.GONE);
            return;
        }
        faviconLoader.load(host, new FaviconLoader.Callback() {
            @Override
            public void onLoaded(String loadedHost, Bitmap bitmap) {
                if (bitmap == null || !loadedHost.equals(icon.getTag())) {
                    return;
                }
                icon.setImageBitmap(bitmap);
                initial.setVisibility(View.GONE);
            }
        });
    }

    private static class Row {
        final int type;
        final String label;
        final HistoryEntry entry;

        private Row(int type, String label, HistoryEntry entry) {
            this.type = type;
            this.label = label;
            this.entry = entry;
        }

        static Row header(String label) {
            return new Row(TYPE_SECTION, label, null);
        }

        static Row entry(HistoryEntry entry) {
            return new Row(TYPE_ENTRY, null, entry);
        }
    }

    private static class SectionHolder {
        TextView label;
    }

    private static class ItemHolder {
        ImageView icon;
        TextView initial;
        TextView name;
        TextView url;
        TextView time;
        ImageButton more;
    }
}
