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
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class TabsActivity extends Activity {
    private static final int TYPE_SECTION = 0;
    private static final int TYPE_TAB = 1;

    private static final int FILTER_ALL = 1;
    private static final int FILTER_PINNED = 2;
    private static final int FILTER_AUDIO = 3;
    private static final int FILTER_PRIVATE = 4;

    private static final int MENU_ADD_BOOKMARK = 1;
    private static final int MENU_MOVE_TO_GROUP = 2;
    private static final int MENU_REMOVE_FROM_GROUP = 3;
    private static final int MENU_CLOSE_TAB = 4;
    private static final int MENU_MUTE_TAB = 5;
    private static final int MENU_DISCARD_TAB = 6;
    private static final int MENU_OPEN_PRIVATE = 7;
    private static final int MENU_PIN_TAB = 8;
    private static final int MENU_COPY_URL = 70;
    private static final int MENU_SHARE_TAB = 71;
    private static final int MENU_MOVE_LEFT = 90;
    private static final int MENU_MOVE_RIGHT = 91;

    private static final int GROUP_MENU_NEW_TAB = 10;
    private static final int GROUP_MENU_EDIT = 11;
    private static final int GROUP_MENU_CLOSE = 12;
    private static final int GROUP_MENU_DELETE = 13;

    private static final int HEADER_MENU_ADD_BOOKMARK = 20;
    private static final int HEADER_MENU_NEW_TAB = 21;
    private static final int HEADER_MENU_NEW_GROUP = 22;
    private static final int HEADER_MENU_CLOSE_ALL = 23;
    private static final int HEADER_MENU_RECENT = 24;
    private static final int HEADER_MENU_CLOSE_OTHERS = 25;
    private static final int HEADER_MENU_CLOSE_DUPLICATES = 26;

    private TabManager tabManager;
    private FaviconLoader faviconLoader;
    private ListView listView;
    private View emptyView;
    private View titleBox;
    private View searchBox;
    private ImageButton searchButton;
    private EditText searchInput;
    private ImageButton filterButton;
    private ImageButton newTabButton;
    private ImageButton moreButton;
    private boolean searchOpen;
    private TextView subtitle;
    private View selectionBar;
    private TextView selectionCount;
    private String query = "";
    private int filter = FILTER_ALL;
    private TabsAdapter adapter;
    private final List<Row> rows = new ArrayList<Row>();
    private final Set<Integer> selected = new HashSet<Integer>();
    private boolean selectionMode;

    private final TabManager.Listener tabsListener = new TabManager.Listener() {
        @Override
        public void onTabsChanged() {
            refreshList();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tabs);

        tabManager = TabManager.get(this);
        faviconLoader = new FaviconLoader();
        listView = findViewById(R.id.tabsList);
        emptyView = findViewById(R.id.tabsEmpty);
        titleBox = findViewById(R.id.tabsTitleBox);
        searchBox = findViewById(R.id.tabsSearchBox);
        searchButton = findViewById(R.id.tabsSearchButton);
        searchInput = findViewById(R.id.tabsSearch);
        filterButton = findViewById(R.id.tabsFilterButton);
        newTabButton = findViewById(R.id.tabsNew);
        moreButton = findViewById(R.id.tabsMenu);
        subtitle = findViewById(R.id.tabsSubtitle);
        selectionBar = findViewById(R.id.tabsSelectionBar);
        selectionCount = findViewById(R.id.tabsSelectionCount);
        ImageButton back = findViewById(R.id.tabsBack);
        View selectAll = findViewById(R.id.tabsSelectAll);
        View closeSelected = findViewById(R.id.tabsCloseSelected);
        View closeSelection = findViewById(R.id.tabsSelectionClose);

        adapter = new TabsAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= rows.size()) {
                    return;
                }
                Row row = rows.get(position);
                if (row.type != TYPE_TAB) {
                    return;
                }
                if (selectionMode) {
                    toggleSelection(row.tab);
                    return;
                }
                BrowserTab current = tabManager.findTab(row.tab.id);
                if (current != null) {
                    selectTab(current);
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
                if (row.type != TYPE_TAB) {
                    return false;
                }
                if (!selectionMode) {
                    selectionMode = true;
                    selectionBar.setVisibility(View.VISIBLE);
                }
                toggleSelection(row.tab);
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
        newTabButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                tabManager.addTab(HomeLayoutStore.homeUrl(TabsActivity.this), 0);
                finish();
            }
        });
        moreButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showHeaderMenu(view);
            }
        });
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSearch();
            }
        });
        searchInput.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_UP) {
                    Drawable end = searchInput.getCompoundDrawablesRelative()[2];
                    if (end != null) {
                        int closeLeft = searchInput.getWidth() - searchInput.getPaddingEnd()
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
        searchInput.addTextChangedListener(new TextWatcher() {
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
        closeSelected.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirmCloseSelected();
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
        searchInput.requestFocus();
        searchInput.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getSystemService(
                        INPUT_METHOD_SERVICE);
                if (imm != null && searchOpen) {
                    imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private void closeSearch() {
        if (!searchOpen) {
            return;
        }
        searchInput.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(
                INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        searchOpen = false;
        applySearchLayout();
        if (searchInput.length() > 0) {
            searchInput.setText("");
        }
        query = "";
        refreshList();
    }

    private void applySearchLayout() {
        int widthDp = screenWidthDp();
        boolean shortScreen = widthDp < 480;
        searchInput.setHint(widthDp < 380
                ? R.string.shortcut_search : R.string.tabs_search_hint);
        if (searchOpen) {
            searchButton.setVisibility(View.GONE);
            searchInput.setVisibility(View.VISIBLE);
            titleBox.setVisibility(shortScreen ? View.GONE : View.VISIBLE);
            newTabButton.setVisibility(shortScreen ? View.GONE : View.VISIBLE);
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
            searchInput.setVisibility(View.GONE);
            titleBox.setVisibility(View.VISIBLE);
            newTabButton.setVisibility(View.VISIBLE);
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
        if (selectionMode) {
            endSelection();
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
        tabManager.addListener(tabsListener);
        refreshList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        BackgroundManager.apply(this, BackgroundStore.TARGET_SETTINGS);
        refreshList();
    }

    @Override
    protected void onStop() {
        tabManager.removeListener(tabsListener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        faviconLoader.shutdownNow();
        super.onDestroy();
    }

    private void refreshList() {
        List<BrowserTab> tabs = tabManager.getTabs();
        List<TabGroup> groups = tabManager.getGroups();
        Set<Integer> liveTabIds = new HashSet<Integer>();
        for (int i = 0; i < tabs.size(); i++) {
            liveTabIds.add(Integer.valueOf(tabs.get(i).id));
        }
        TabPreviewStore.prune(liveTabIds);

        String needle = query.toLowerCase(Locale.US);
        boolean filtering = !needle.isEmpty() || filter != FILTER_ALL;
        rows.clear();
        Set<Integer> available = new HashSet<Integer>();
        int matchingCount = 0;

        for (int i = 0; i < groups.size(); i++) {
            TabGroup group = groups.get(i);
            List<BrowserTab> groupTabs = new ArrayList<BrowserTab>();
            for (int j = 0; j < tabs.size(); j++) {
                BrowserTab tab = tabs.get(j);
                if (tab.groupId == group.id && matchesTab(tab, needle)) {
                    groupTabs.add(tab);
                }
            }
            matchingCount += groupTabs.size();
            boolean collapsed = group.collapsed && !filtering;
            if (!filtering || !groupTabs.isEmpty()) {
                rows.add(Row.groupSection(group, groupTabs.size(), collapsed));
                if (!collapsed) {
                    for (int j = 0; j < groupTabs.size(); j++) {
                        BrowserTab tab = groupTabs.get(j);
                        rows.add(Row.tab(tab));
                        available.add(Integer.valueOf(tab.id));
                    }
                }
            }
        }

        List<BrowserTab> ungrouped = new ArrayList<BrowserTab>();
        for (int i = 0; i < tabs.size(); i++) {
            BrowserTab tab = tabs.get(i);
            if (tab.groupId != 0 && tabManager.findGroup(tab.groupId) != null) {
                continue;
            }
            if (matchesTab(tab, needle)) {
                ungrouped.add(tab);
            }
        }
        matchingCount += ungrouped.size();
        if (!ungrouped.isEmpty()) {
            rows.add(Row.section(getString(groups.isEmpty()
                    ? R.string.tabs_section_open : R.string.tabs_other)));
            for (int i = 0; i < ungrouped.size(); i++) {
                BrowserTab tab = ungrouped.get(i);
                rows.add(Row.tab(tab));
                available.add(Integer.valueOf(tab.id));
            }
        }

        if (selectionMode) {
            selected.retainAll(available);
            if (selected.isEmpty()) {
                selectionMode = false;
            }
        }
        adapter.notifyDataSetChanged();
        updateSelectionBar();
        subtitle.setText(getResources().getQuantityString(R.plurals.tabs_count,
                matchingCount, matchingCount));
    }

    private boolean matchesTab(BrowserTab tab, String needle) {
        return matchesFilter(tab) && matchesQuery(tab, needle);
    }

    private boolean matchesFilter(BrowserTab tab) {
        switch (filter) {
            case FILTER_PINNED:
                return tab.pinned;
            case FILTER_AUDIO:
                return tab.audible || tab.muted;
            case FILTER_PRIVATE:
                return tabManager.isPrivate(tab.id);
            case FILTER_ALL:
            default:
                return true;
        }
    }

    private boolean matchesQuery(BrowserTab tab, String needle) {
        if (needle.isEmpty()) {
            return true;
        }
        return contains(displayName(tab), needle)
                || contains(tab.url, needle)
                || contains(displayUrl(tab), needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.US).contains(needle);
    }

    private void showFilterMenu() {
        final int[] ids = {FILTER_ALL, FILTER_PINNED, FILTER_AUDIO, FILTER_PRIVATE};
        int[] labels = {R.string.tabs_filter_all, R.string.tabs_filter_pinned,
                R.string.tabs_filter_audio, R.string.tabs_filter_private};
        KsDialog.menu(this, R.string.tabs_filter, ids, labels, null, filter - 1,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        filter = ids[index];
                        refreshList();
                    }
                });
    }

    private void toggleSelection(BrowserTab tab) {
        Integer key = Integer.valueOf(tab.id);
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
        List<BrowserTab> visibleTabs = visibleTabs();
        if (visibleTabs.isEmpty()) {
            return;
        }
        boolean allSelected = true;
        for (int i = 0; i < visibleTabs.size(); i++) {
            if (!selected.contains(Integer.valueOf(visibleTabs.get(i).id))) {
                allSelected = false;
                break;
            }
        }
        selected.clear();
        if (!allSelected) {
            for (int i = 0; i < visibleTabs.size(); i++) {
                selected.add(Integer.valueOf(visibleTabs.get(i).id));
            }
        }
        if (selected.isEmpty()) {
            endSelection();
            return;
        }
        refreshList();
    }

    private List<BrowserTab> visibleTabs() {
        List<BrowserTab> result = new ArrayList<BrowserTab>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.type == TYPE_TAB) {
                result.add(row.tab);
            }
        }
        return result;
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
            selectionCount.setText(getString(R.string.tabs_selected_count,
                    selected.size()));
        }
    }

    private void confirmCloseSelected() {
        final List<Integer> ids = new ArrayList<Integer>(selected);
        if (ids.isEmpty()) {
            endSelection();
            return;
        }
        int count = ids.size();
        KsDialog.confirmDanger(this, R.string.tabs_close_selected_title,
                getResources().getQuantityString(R.plurals.tabs_close_selected_message,
                        count, count),
                R.string.tabs_cancel, R.string.tabs_close_selected,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        for (int i = 0; i < ids.size(); i++) {
                            tabManager.closeTab(ids.get(i).intValue());
                        }
                        endSelection();
                    }
                });
    }

    private String displayName(BrowserTab tab) {
        if (tab.isHome()) {
            return getString(R.string.tabs_new_tab_title);
        }
        if (!TextUtils.isEmpty(tab.title)) {
            return tab.title;
        }
        String host = hostOf(tab.url);
        return TextUtils.isEmpty(host) ? tab.url : host;
    }

    private String displayUrl(BrowserTab tab) {
        if (tab.isHome()) {
            return getString(R.string.tabs_home_page);
        }
        return tab.url == null ? "" : tab.url;
    }

    private String rowUrl(BrowserTab tab) {
        if (tab.isHome()) {
            return getString(R.string.tabs_home_page);
        }
        String host = displayHost(tab.url);
        return TextUtils.isEmpty(host) ? displayUrl(tab) : host;
    }

    private String statusLine(BrowserTab tab, boolean privateTab, boolean active) {
        List<String> parts = new ArrayList<String>();
        if (active) {
            parts.add(getString(R.string.tabs_status_active));
        }
        if (privateTab) {
            parts.add(getString(R.string.tabs_status_private));
        }
        if (tab.pinned) {
            parts.add(getString(R.string.tabs_status_pinned));
        }
        if (tab.audible) {
            parts.add(getString(R.string.tabs_audible_description));
        }
        if (tab.muted) {
            parts.add(getString(R.string.tabs_muted_description));
        }
        if (tab.discarded) {
            parts.add(getString(R.string.tabs_status_discarded));
        }
        if (parts.isEmpty()) {
            parts.add(getString(R.string.tabs_status_open));
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                builder.append(" \u00B7 ");
            }
            builder.append(parts.get(i));
        }
        return builder.toString();
    }

    private static String hostOf(String url) {
        if (TextUtils.isEmpty(url)) {
            return "";
        }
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
        return host.isEmpty() ? (url == null ? "" : url) : host;
    }

    private static String initialFor(BrowserTab tab) {
        if (tab.isHome()) {
            return "KS";
        }
        String name = tab.title;
        if (TextUtils.isEmpty(name)) {
            name = hostOf(tab.url);
        }
        String[] parts = String.valueOf(name == null ? "" : name).trim().split("\\s+");
        if (parts.length > 1 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return (parts[0].substring(0, 1) + parts[1].substring(0, 1))
                    .toUpperCase(Locale.US);
        }
        String value = parts.length > 0 ? parts[0] : "";
        if (value.isEmpty()) {
            return "?";
        }
        return value.substring(0, Math.min(2, value.length())).toUpperCase(Locale.US);
    }

    private void selectTab(BrowserTab tab) {
        tabManager.selectTab(tab.id);
        finish();
    }

    private void showTabMenu(View anchor, final BrowserTab tab) {
        List<Integer> ids = new ArrayList<Integer>();
        List<Integer> labels = new ArrayList<Integer>();
        List<Integer> icons = new ArrayList<Integer>();
        if (!tab.isHome()) {
            ids.add(MENU_ADD_BOOKMARK);
            labels.add(R.string.tabs_add_bookmark);
            icons.add(R.drawable.ic_bookmark);
            ids.add(MENU_COPY_URL);
            labels.add(R.string.action_copy);
            icons.add(R.drawable.ic_menu_copy);
            ids.add(MENU_SHARE_TAB);
            labels.add(R.string.action_share);
            icons.add(R.drawable.ic_menu_share);
        }
        ids.add(MENU_MOVE_TO_GROUP);
        labels.add(R.string.tabs_move_to_group);
        icons.add(R.drawable.ic_folder);
        if (tab.groupId != 0) {
            ids.add(MENU_REMOVE_FROM_GROUP);
            labels.add(R.string.tabs_remove_from_group);
            icons.add(R.drawable.ic_close);
        }
        ids.add(MENU_OPEN_PRIVATE);
        labels.add(R.string.tabs_open_private);
        icons.add(R.drawable.ic_shield);
        ids.add(MENU_PIN_TAB);
        labels.add(tab.pinned ? R.string.tabs_unpin : R.string.tabs_pin);
        icons.add(R.drawable.ic_pin);
        ids.add(MENU_MOVE_LEFT);
        labels.add(R.string.tabs_move_left);
        icons.add(R.drawable.ic_chevron_left);
        ids.add(MENU_MOVE_RIGHT);
        labels.add(R.string.tabs_move_right);
        icons.add(R.drawable.ic_chevron_right);
        ids.add(MENU_MUTE_TAB);
        labels.add(tab.muted ? R.string.tabs_unmute : R.string.tabs_mute);
        icons.add(R.drawable.ic_volume_off);
        if (tab.id != tabManager.getActiveTabId()) {
            ids.add(MENU_DISCARD_TAB);
            labels.add(R.string.tabs_discard);
            icons.add(R.drawable.ic_close);
        }
        ids.add(MENU_CLOSE_TAB);
        labels.add(R.string.tabs_close);
        icons.add(R.drawable.ic_close);
        final int[] idArray = toIntArray(ids);
        KsDialog.menu(this, 0, idArray, toIntArray(labels), toIntArray(icons), -1,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        switch (idArray[index]) {
                            case MENU_ADD_BOOKMARK:
                                addBookmark(tab);
                                break;
                            case MENU_COPY_URL:
                                copyTabUrl(tab);
                                break;
                            case MENU_SHARE_TAB:
                                shareTab(tab);
                                break;
                            case MENU_MOVE_TO_GROUP:
                                showMoveToGroup(tab);
                                break;
                            case MENU_REMOVE_FROM_GROUP:
                                tabManager.moveTabToGroup(tab.id, 0);
                                break;
                            case MENU_OPEN_PRIVATE:
                                openPrivateTab(tab);
                                break;
                            case MENU_PIN_TAB:
                                tabManager.setPinned(tab.id, !tab.pinned);
                                break;
                            case MENU_MOVE_LEFT:
                                tabManager.moveTab(tab.id, -1);
                                break;
                            case MENU_MOVE_RIGHT:
                                tabManager.moveTab(tab.id, 1);
                                break;
                            case MENU_MUTE_TAB:
                                tabManager.toggleMuted(tab.id);
                                break;
                            case MENU_DISCARD_TAB:
                                tabManager.discardTab(tab.id);
                                break;
                            case MENU_CLOSE_TAB:
                                tabManager.closeTab(tab.id);
                                break;
                            default:
                                break;
                        }
                    }
                });
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    private void copyTabUrl(BrowserTab tab) {
        String url = tab == null || tab.url == null ? "" : tab.url;
        if (TextUtils.isEmpty(url.trim())) {
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", url));
        KsToast.show(this, R.string.url_copied);
    }

    private void shareTab(BrowserTab tab) {
        String url = tab == null || tab.url == null ? "" : tab.url;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, url);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_chooser)));
        } catch (ActivityNotFoundException exception) {
            KsToast.show(this, R.string.no_app_found);
        }
    }

    private void openPrivateTab(BrowserTab tab) {
        if (tab == null) {
            return;
        }
        BrowserTab created = tabManager.addTab(tab.url, tab.groupId);
        tabManager.setPrivate(created.id, true);
        tabManager.selectTab(created.id);
        finish();
    }

    private void addBookmark(BrowserTab tab) {
        if (tab == null || tab.isHome()) {
            KsToast.show(this, R.string.tabs_bookmark_failed);
            return;
        }
        String name = TextUtils.isEmpty(tab.title) ? hostOf(tab.url) : tab.title;
        int result = BookmarkRepository.add(this, name, tab.url);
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

    private void showMoveToGroup(final BrowserTab tab) {
        GroupPickerDialog.show(this, tabManager, tab.groupId, new GroupPickerDialog.Listener() {
            @Override
            public void onGroupSelected(TabGroup group) {
                tabManager.moveTabToGroup(tab.id, group.id);
            }

            @Override
            public void onNewGroup() {
                promptNewGroupForTab(tab);
            }

            @Override
            public void onRemoveFromGroup() {
                tabManager.moveTabToGroup(tab.id, 0);
            }
        });
    }

    private void promptNewGroupForTab(final BrowserTab tab) {
        GroupEditDialog.show(this, R.string.tabs_new_group, R.string.tabs_create, "",
                GroupStyle.DEFAULT_ICON, GroupStyle.DEFAULT_COLOR,
                new GroupEditDialog.Listener() {
                    @Override
                    public void onSave(String name, String icon, int color) {
                        TabGroup group = tabManager.createGroup(name, icon, color);
                        tabManager.moveTabToGroup(tab.id, group.id);
                    }
                });
    }

    private void promptCreateGroup() {
        GroupEditDialog.show(this, R.string.tabs_new_group, R.string.tabs_create, "",
                GroupStyle.DEFAULT_ICON, GroupStyle.DEFAULT_COLOR,
                new GroupEditDialog.Listener() {
                    @Override
                    public void onSave(String name, String icon, int color) {
                        tabManager.createGroup(name, icon, color);
                    }
                });
    }

    private void promptEditGroup(final TabGroup group) {
        GroupEditDialog.show(this, R.string.tabs_group_edit, R.string.tabs_save, group.name,
                group.icon, group.color, new GroupEditDialog.Listener() {
                    @Override
                    public void onSave(String name, String icon, int color) {
                        tabManager.updateGroup(group.id, name, icon, color);
                    }
                });
    }

    private void showGroupMenu(View anchor, final TabGroup group) {
        final int[] ids = {GROUP_MENU_NEW_TAB, GROUP_MENU_EDIT, GROUP_MENU_CLOSE,
                GROUP_MENU_DELETE};
        int[] labels = {R.string.tabs_group_new_tab, R.string.tabs_group_edit,
                R.string.tabs_group_close, R.string.tabs_group_delete};
        int[] icons = {R.drawable.ic_add, R.drawable.ic_edit, R.drawable.ic_close,
                R.drawable.ic_delete};
        KsDialog.menu(this, 0, ids, labels, icons, -1, new KsDialog.ChoiceAction() {
            @Override
            public void run(int index) {
                switch (ids[index]) {
                    case GROUP_MENU_NEW_TAB:
                        tabManager.addTab(HomeLayoutStore.homeUrl(TabsActivity.this), group.id);
                        finish();
                        break;
                    case GROUP_MENU_EDIT:
                        promptEditGroup(group);
                        break;
                    case GROUP_MENU_CLOSE:
                        confirmCloseGroup(group);
                        break;
                    case GROUP_MENU_DELETE:
                        confirmDeleteGroup(group);
                        break;
                    default:
                        break;
                }
            }
        });
    }

    private void confirmCloseGroup(final TabGroup group) {
        KsDialog.confirm(this, R.string.tabs_group_close_title,
                getString(R.string.tabs_group_close_message, group.name),
                R.string.tabs_cancel, R.string.tabs_group_close,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        tabManager.closeGroup(group.id);
                    }
                });
    }

    private void confirmDeleteGroup(final TabGroup group) {
        KsDialog.confirmDanger(this, R.string.tabs_group_delete_title,
                getString(R.string.tabs_group_delete_message, group.name),
                R.string.tabs_cancel, R.string.tabs_delete,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        tabManager.deleteGroup(group.id);
                    }
                });
    }

    private void showHeaderMenu(View anchor) {
        List<Integer> ids = new ArrayList<Integer>();
        List<Integer> labels = new ArrayList<Integer>();
        List<Integer> icons = new ArrayList<Integer>();
        BrowserTab activeTab = tabManager.getActiveTab();
        if (activeTab != null && !activeTab.isHome()) {
            ids.add(HEADER_MENU_ADD_BOOKMARK);
            labels.add(R.string.tabs_add_bookmark);
            icons.add(R.drawable.ic_bookmark);
        }
        ids.add(HEADER_MENU_NEW_TAB);
        labels.add(R.string.tabs_new_tab);
        icons.add(R.drawable.ic_add);
        ids.add(HEADER_MENU_NEW_GROUP);
        labels.add(R.string.tabs_new_group);
        icons.add(R.drawable.ic_folder);
        ids.add(HEADER_MENU_CLOSE_OTHERS);
        labels.add(R.string.tabs_close_others);
        icons.add(R.drawable.ic_close);
        ids.add(HEADER_MENU_CLOSE_DUPLICATES);
        labels.add(R.string.tabs_close_duplicates);
        icons.add(R.drawable.ic_close);
        ids.add(HEADER_MENU_RECENT);
        labels.add(R.string.tabs_recently_closed);
        icons.add(R.drawable.ic_history);
        ids.add(HEADER_MENU_CLOSE_ALL);
        labels.add(R.string.tabs_close_all);
        icons.add(R.drawable.ic_close);
        final int[] idArray = toIntArray(ids);
        KsDialog.menu(this, 0, idArray, toIntArray(labels), toIntArray(icons), -1,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        switch (idArray[index]) {
                            case HEADER_MENU_ADD_BOOKMARK:
                                addBookmark(tabManager.getActiveTab());
                                break;
                            case HEADER_MENU_NEW_TAB:
                                tabManager.addTab(HomeLayoutStore.homeUrl(TabsActivity.this), 0);
                                finish();
                                break;
                            case HEADER_MENU_NEW_GROUP:
                                promptCreateGroup();
                                break;
                            case HEADER_MENU_CLOSE_OTHERS:
                                confirmCloseOthers();
                                break;
                            case HEADER_MENU_CLOSE_DUPLICATES:
                                confirmCloseDuplicates();
                                break;
                            case HEADER_MENU_RECENT:
                                showRecentlyClosed();
                                break;
                            case HEADER_MENU_CLOSE_ALL:
                                confirmCloseAll();
                                break;
                            default:
                                break;
                        }
                    }
                });
    }

    private void confirmCloseOthers() {
        final BrowserTab active = tabManager.getActiveTab();
        if (active == null) {
            return;
        }
        KsDialog.confirm(this, R.string.tabs_close_others_title,
                getString(R.string.tabs_close_others_message),
                R.string.tabs_cancel, R.string.tabs_close_others,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        tabManager.closeOtherTabs(active.id);
                    }
                });
    }

    private void confirmCloseDuplicates() {
        KsDialog.confirm(this, R.string.tabs_close_duplicates_title,
                getString(R.string.tabs_close_duplicates_message),
                R.string.tabs_cancel, R.string.tabs_close_duplicates,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        int closed = tabManager.closeDuplicateTabs();
                        if (closed == 0) {
                            KsToast.show(TabsActivity.this, R.string.tabs_no_duplicates);
                        }
                    }
                });
    }

    private void showRecentlyClosed() {
        final List<TabManager.ClosedTab> closed = tabManager.getRecentlyClosed();
        if (closed.isEmpty()) {
            KsToast.show(this, R.string.tabs_no_recently_closed);
            return;
        }
        CharSequence[] labels = new CharSequence[closed.size()];
        for (int i = 0; i < closed.size(); i++) {
            TabManager.ClosedTab item = closed.get(i);
            String label = TextUtils.isEmpty(item.title) ? hostOf(item.url) : item.title;
            labels[i] = label;
        }
        KsDialog.items(this, R.string.tabs_recently_closed, labels,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (tabManager.reopenClosed(index) != null) {
                            finish();
                        }
                    }
                });
    }

    private void confirmCloseAll() {
        KsDialog.confirm(this, R.string.tabs_close_all_title,
                getString(R.string.tabs_close_all_message),
                R.string.tabs_cancel, R.string.tabs_close_all,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        tabManager.closeAllTabs();
                        finish();
                    }
                });
    }

    private void bindFavicon(final EntryHolder holder, final BrowserTab tab) {
        String host = groupHost(tab.url);
        holder.favicon.setTag(host);
        holder.favicon.setImageDrawable(null);
        holder.initial.setText(initialFor(tab));
        holder.initial.setVisibility(View.VISIBLE);
        if (tab.isHome()) {
            return;
        }
        if (tab.favicon != null) {
            holder.favicon.setImageBitmap(tab.favicon);
            holder.initial.setVisibility(View.GONE);
            return;
        }
        if (TextUtils.isEmpty(host)) {
            return;
        }
        Bitmap cached = faviconLoader.get(host);
        if (cached != null) {
            holder.favicon.setImageBitmap(cached);
            holder.initial.setVisibility(View.GONE);
            return;
        }
        faviconLoader.load(host, new FaviconLoader.Callback() {
            @Override
            public void onLoaded(String loadedHost, Bitmap bitmap) {
                if (bitmap == null || !loadedHost.equals(holder.favicon.getTag())) {
                    return;
                }
                holder.favicon.setImageBitmap(bitmap);
                holder.initial.setVisibility(View.GONE);
            }
        });
    }

    private class TabsAdapter extends BaseAdapter {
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
            return row.type == TYPE_TAB ? row.tab.id : -1L;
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
            return rows.get(position).type == TYPE_TAB;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = getItem(position);
            if (row.type == TYPE_SECTION) {
                SectionHolder holder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(TabsActivity.this)
                            .inflate(R.layout.item_tab_section, parent, false);
                    holder = new SectionHolder();
                    holder.icon = convertView.findViewById(R.id.tabSectionIcon);
                    holder.label = convertView.findViewById(R.id.tabSectionLabel);
                    holder.chevron = convertView.findViewById(R.id.tabSectionChevron);
                    holder.more = convertView.findViewById(R.id.tabSectionMore);
                    convertView.setTag(holder);
                } else {
                    holder = (SectionHolder) convertView.getTag();
                }
                if (row.group != null) {
                    holder.icon.setVisibility(View.VISIBLE);
                    holder.icon.setImageResource(GroupStyle.iconRes(row.group.icon));
                    holder.icon.setColorFilter(row.group.color);
                    holder.label.setText(row.group.name + " "
                            + getString(R.string.tabs_group_count, row.groupCount));
                    holder.chevron.setVisibility(View.VISIBLE);
                    holder.chevron.setImageResource(row.collapsed
                            ? R.drawable.ic_chevron_right : R.drawable.ic_chevron_down);
                    holder.more.setVisibility(View.VISIBLE);
                    final int groupId = row.group.id;
                    holder.more.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View view) {
                            TabGroup current = tabManager.findGroup(groupId);
                            if (current != null) {
                                showGroupMenu(view, current);
                            }
                        }
                    });
                    convertView.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View view) {
                            TabGroup current = tabManager.findGroup(groupId);
                            if (current != null) {
                                tabManager.setGroupCollapsed(current.id, !current.collapsed);
                            }
                        }
                    });
                    convertView.setClickable(true);
                    convertView.setFocusable(true);
                } else {
                    holder.icon.setVisibility(View.GONE);
                    holder.icon.setColorFilter(null);
                    holder.label.setText(row.label);
                    holder.chevron.setVisibility(View.GONE);
                    holder.more.setVisibility(View.GONE);
                    holder.more.setOnClickListener(null);
                    convertView.setOnClickListener(null);
                    convertView.setClickable(false);
                    convertView.setFocusable(false);
                }
                return convertView;
            }

            final BrowserTab tab = row.tab;
            EntryHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(TabsActivity.this)
                        .inflate(R.layout.item_tab_entry, parent, false);
                holder = new EntryHolder();
                holder.favicon = convertView.findViewById(R.id.tabEntryFavicon);
                holder.initial = convertView.findViewById(R.id.tabEntryInitial);
                holder.name = convertView.findViewById(R.id.tabName);
                holder.url = convertView.findViewById(R.id.tabUrl);
                holder.status = convertView.findViewById(R.id.tabStatus);
                holder.audio = convertView.findViewById(R.id.tabAudio);
                holder.more = convertView.findViewById(R.id.tabMore);
                convertView.setTag(holder);
            } else {
                holder = (EntryHolder) convertView.getTag();
            }

            boolean active = tab.id == tabManager.getActiveTabId();
            boolean privateTab = tabManager.isPrivate(tab.id);
            boolean selectedRow = selectionMode
                    && selected.contains(Integer.valueOf(tab.id));
            boolean highlighted = selectionMode ? selectedRow : active;
            InnerPageStyler.setBackgroundResource(TabsActivity.this, convertView,
                    highlighted
                            ? R.drawable.bg_choice_card_selected
                            : R.drawable.bg_settings_row_accent);
            holder.name.setText(displayName(tab));
            if (tab.pinned) {
                Drawable pin = getDrawable(R.drawable.ic_pin);
                if (pin != null) {
                    pin.setBounds(0, 0, dp(12), dp(12));
                    pin.setTint(getResources().getColor(R.color.ks_muted));
                }
                holder.name.setCompoundDrawables(pin, null, null, null);
                holder.name.setCompoundDrawablePadding(dp(4));
            } else {
                holder.name.setCompoundDrawables(null, null, null, null);
            }
            holder.url.setText(rowUrl(tab));
            holder.status.setText(statusLine(tab, privateTab, active));
            holder.audio.setVisibility(tab.audible || tab.muted
                    ? View.VISIBLE : View.GONE);
            holder.audio.setAlpha(tab.muted ? 0.45f : 1f);
            holder.audio.setImageResource(tab.muted
                    ? R.drawable.ic_volume_off : R.drawable.ic_volume_up);
            holder.audio.setContentDescription(getString(tab.muted
                    ? R.string.tabs_muted_description : R.string.tabs_audible_description));
            holder.audio.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    tabManager.toggleMuted(tab.id);
                }
            });
            holder.more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    BrowserTab current = tabManager.findTab(tab.id);
                    if (current != null) {
                        showTabMenu(view, current);
                    }
                }
            });
            bindFavicon(holder, tab);
            return convertView;
        }
    }

    private static final class Row {
        final int type;
        final String label;
        final TabGroup group;
        final int groupCount;
        final boolean collapsed;
        final BrowserTab tab;

        private Row(int type, String label, TabGroup group, int groupCount, boolean collapsed,
                    BrowserTab tab) {
            this.type = type;
            this.label = label;
            this.group = group;
            this.groupCount = groupCount;
            this.collapsed = collapsed;
            this.tab = tab;
        }

        static Row section(String label) {
            return new Row(TYPE_SECTION, label, null, 0, false, null);
        }

        static Row groupSection(TabGroup group, int count, boolean collapsed) {
            return new Row(TYPE_SECTION, null, group, count, collapsed, null);
        }

        static Row tab(BrowserTab tab) {
            return new Row(TYPE_TAB, null, null, 0, false, tab);
        }
    }

    private static final class SectionHolder {
        ImageView icon;
        TextView label;
        ImageView chevron;
        ImageButton more;
    }

    private static final class EntryHolder {
        ImageView favicon;
        TextView initial;
        TextView name;
        TextView url;
        TextView status;
        ImageButton audio;
        ImageButton more;
    }
}
