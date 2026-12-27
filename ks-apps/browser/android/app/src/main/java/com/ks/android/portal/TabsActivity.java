package com.ks.android.portal;

import android.app.Activity;
import android.content.ClipData;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class TabsActivity extends Activity {
    private static final int TYPE_SECTION = 0;
    private static final int TYPE_GROUP = 1;
    private static final int TYPE_TAB_ROW = 2;
    private static final int TYPE_GROUP_TABS = 3;

    private static final int MENU_MOVE_TO_GROUP = 2;
    private static final int MENU_CLOSE_TAB = 4;
    private static final int MENU_MUTE_TAB = 5;
    private static final int MENU_OPEN_PRIVATE = 7;
    private static final int MENU_PIN_TAB = 8;
    private static final int MENU_MOVE_LEFT = 90;
    private static final int MENU_MOVE_RIGHT = 91;

    private static final int GROUP_MENU_NEW_TAB = 10;
    private static final int GROUP_MENU_EDIT = 11;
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
    private TextView emptyView;
    private TextView subtitle;
    private View titleBox;
    private View searchBox;
    private ImageButton searchButton;
    private EditText searchInput;
    private boolean searchOpen;
    private String query = "";
    private TabsAdapter adapter;
    private final List<Row> rows = new ArrayList<Row>();
    private final Map<Integer, Integer> groupScrollPositions =
            new HashMap<Integer, Integer>();
    private int previewHeightPx;
    private int cardWidthPx;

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
        BrowserTab activeTab = tabManager.getActiveTab();
        tabManager.collapseGroupsExcept(activeTab == null ? 0 : activeTab.groupId);
        faviconLoader = new FaviconLoader();
        float density = getResources().getDisplayMetrics().density;
        int screenWidthDp = Math.round(
                getResources().getDisplayMetrics().widthPixels / density);
        int cardWidthDp = Math.max(120, (screenWidthDp - 28) / 2);
        cardWidthPx = dp(cardWidthDp);
        int previewDp = Math.max(190, Math.min(310,
                Math.round(cardWidthDp * 1.38f)));
        previewHeightPx = dp(previewDp);

        listView = findViewById(R.id.tabsList);
        emptyView = findViewById(R.id.tabsEmpty);
        subtitle = findViewById(R.id.tabsSubtitle);
        titleBox = findViewById(R.id.tabsTitleBox);
        searchBox = findViewById(R.id.tabsSearchBox);
        searchButton = findViewById(R.id.tabsSearchButton);
        searchInput = findViewById(R.id.tabsSearch);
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
            }

            @Override
            public void afterTextChanged(Editable text) {
                query = text == null ? "" : text.toString().trim();
                refreshList();
            }
        });
        ImageButton back = findViewById(R.id.tabsBack);
        ImageButton newTab = findViewById(R.id.tabsNew);
        ImageButton menu = findViewById(R.id.tabsMenu);

        adapter = new TabsAdapter();
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        if (Build.VERSION.SDK_INT >= 24) {
            listView.setOnDragListener(new View.OnDragListener() {
                @Override
                public boolean onDrag(View view, android.view.DragEvent event) {
                    if (event.getAction() == android.view.DragEvent.ACTION_DROP) {
                        ClipData clip = event.getClipData();
                        if (clip == null || clip.getItemCount() == 0) {
                            return false;
                        }
                        int draggedId;
                        try {
                            draggedId = Integer.parseInt(
                                    clip.getItemAt(0).getText().toString());
                        } catch (RuntimeException ignored) {
                            return false;
                        }
                        int position = listView.pointToPosition(
                                (int) event.getX(), (int) event.getY());
                        if (position < 0 || position >= rows.size()) {
                            return false;
                        }
                        Row target = rows.get(position);
                        if (target.type == TYPE_TAB_ROW && !target.tabs.isEmpty()) {
                            int index = 0;
                            if (target.tabs.size() > 1) {
                                View child = listView.getChildAt(
                                        position - listView.getFirstVisiblePosition());
                                if (child != null
                                        && event.getX() - child.getLeft()
                                        > child.getWidth() / 2f) {
                                    index = 1;
                                }
                            }
                            BrowserTab targetTab = target.tabs.get(index);
                            if (targetTab.id != draggedId) {
                                tabManager.moveTabBefore(draggedId, targetTab.id);
                                refreshList();
                                return true;
                            }
                        }
                    }
                    return true;
                }
            });
        }

        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        newTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                tabManager.addTab(HomeLayoutStore.homeUrl(TabsActivity.this), 0);
                finish();
            }
        });
        menu.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showHeaderMenu(view);
            }
        });

        refreshList();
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

    private void refreshList() {
        List<BrowserTab> tabs = tabManager.getTabs();
        List<TabGroup> groups = tabManager.getGroups();
        Set<Integer> liveTabIds = new HashSet<Integer>();
        for (int i = 0; i < tabs.size(); i++) {
            liveTabIds.add(Integer.valueOf(tabs.get(i).id));
        }
        TabPreviewStore.prune(liveTabIds);
        rows.clear();
        if (!query.isEmpty()) {
            String needle = query.toLowerCase(Locale.US);
            int matches = 0;
            for (int i = 0; i < tabs.size(); i++) {
                BrowserTab tab = tabs.get(i);
                String haystack = (displayName(tab) + " " + displayUrl(tab))
                        .toLowerCase(Locale.US);
                if (haystack.contains(needle)) {
                    addTabRow(rows, tab);
                    matches++;
                }
            }
            if (matches == 0) {
                emptyView.setText(R.string.tabs_search_empty);
            } else {
                emptyView.setText(R.string.tabs_empty);
            }
            adapter.notifyDataSetChanged();
            subtitle.setText(getResources().getQuantityString(R.plurals.tabs_count,
                    matches, matches));
            return;
        }
        emptyView.setText(R.string.tabs_empty);
        for (int i = 0; i < groups.size(); i++) {
            TabGroup group = groups.get(i);
            rows.add(Row.group(group));
            if (group.collapsed) {
                continue;
            }
            List<BrowserTab> groupTabs = new ArrayList<BrowserTab>();
            for (int j = 0; j < tabs.size(); j++) {
                BrowserTab tab = tabs.get(j);
                if (tab.groupId == group.id) {
                    groupTabs.add(tab);
                }
            }
            if (!groupTabs.isEmpty()) {
                rows.add(Row.groupTabs(group, groupTabs));
            }
        }
        boolean hasUngrouped = false;
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).groupId == 0) {
                hasUngrouped = true;
                break;
            }
        }
        if (!groups.isEmpty() && hasUngrouped) {
            rows.add(Row.section(getString(R.string.tabs_other)));
        }
        for (int i = 0; i < tabs.size(); i++) {
            BrowserTab tab = tabs.get(i);
            if (tab.groupId == 0) {
                addTabRow(rows, tab);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        subtitle.setText(getResources().getQuantityString(R.plurals.tabs_count,
                tabs.size(), tabs.size()));
    }

    private void addTabRow(List<Row> list, BrowserTab tab) {
        if (!list.isEmpty()) {
            Row last = list.get(list.size() - 1);
            if (last.type == TYPE_TAB_ROW && last.tabs.size() == 1) {
                last.tabs.add(tab);
                return;
            }
        }
        list.add(Row.tabRow(tab));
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
        return tab.url;
    }

    private static String hostOf(String url) {
        String host = Uri.parse(url).getHost();
        return host == null ? "" : host;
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showTabMenu(View anchor, final BrowserTab tab) {
        if (tab == null) {
            return;
        }
        List<Integer> ids = new ArrayList<Integer>();
        List<KsDialog.MenuAction> actionList = new ArrayList<KsDialog.MenuAction>();
        ids.add(Integer.valueOf(MENU_MOVE_TO_GROUP));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_move_to_group,
                R.drawable.ic_folder, true).rowHeight(35).fillWidth());
        ids.add(Integer.valueOf(MENU_OPEN_PRIVATE));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_open_private,
                R.drawable.ic_shield, true).rowHeight(35).fillWidth());
        ids.add(Integer.valueOf(MENU_PIN_TAB));
        actionList.add(new KsDialog.MenuAction(
                tab.pinned ? R.string.tabs_unpin : R.string.tabs_pin,
                R.drawable.ic_pin, true).iconOnly());
        ids.add(Integer.valueOf(MENU_MOVE_LEFT));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_move_left,
                R.drawable.ic_chevron_left, true).iconOnly());
        ids.add(Integer.valueOf(MENU_MOVE_RIGHT));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_move_right,
                R.drawable.ic_chevron_right, true).iconOnly());
        ids.add(Integer.valueOf(MENU_MUTE_TAB));
        actionList.add(new KsDialog.MenuAction(
                tab.muted ? R.string.tabs_unmute : R.string.tabs_mute,
                tab.muted ? R.drawable.ic_volume_up : R.drawable.ic_volume_off,
                true).iconOnly());
        ids.add(Integer.valueOf(MENU_CLOSE_TAB));
        actionList.add(new KsDialog.MenuAction(R.string.tabs_close,
                R.drawable.ic_close, true).iconOnly());
        final int[] idArray = toIntArray(ids);
        KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);
        KsDialog.menu(this, 0, idArray, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        switch (idArray[index]) {
                            case MENU_MOVE_TO_GROUP:
                                showMoveToGroup(tab);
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
                            case MENU_CLOSE_TAB:
                                tabManager.closeTab(tab.id);
                                break;
                            default:
                                break;
                        }
                    }
                }, false, buildTabMenuHeader(tab), null);
    }

    private View buildTabMenuHeader(BrowserTab tab) {
        View header = LayoutInflater.from(this)
                .inflate(R.layout.item_menu_header, null, false);
        OctagonIconView icon = header.findViewById(R.id.menuHeaderIcon);
        Bitmap favicon = tab.favicon;
        if (favicon == null && !tab.isHome()) {
            String host = hostOf(tab.url);
            if (!TextUtils.isEmpty(host)) {
                favicon = faviconLoader.get(host);
            }
        }
        if (favicon != null) {
            icon.setArtwork(true);
            icon.setImageBitmap(favicon);
        } else {
            icon.setArtwork(false);
            icon.setImageResource(tab.isHome() ? R.drawable.ic_home : R.drawable.ic_globe);
        }
        TextView title = header.findViewById(R.id.menuHeaderTitle);
        TextView subtitle = header.findViewById(R.id.menuHeaderSubtitle);
        title.setText(displayName(tab));
        subtitle.setText(displayUrl(tab));
        subtitle.setVisibility(View.VISIBLE);
        return header;
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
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

    private View buildGroupMenuHeader(TabGroup group) {
        View header = LayoutInflater.from(this)
                .inflate(R.layout.item_menu_header, null, false);
        OctagonIconView icon = header.findViewById(R.id.menuHeaderIcon);
        Drawable drawable = GroupStyle.iconDrawable(this, group.icon, group.color);
        if (drawable != null) {
            icon.setArtwork(true);
            icon.setImageDrawable(drawable);
        } else {
            icon.setArtwork(false);
            icon.setImageResource(GroupStyle.iconRes(group.icon));
        }
        TextView title = header.findViewById(R.id.menuHeaderTitle);
        TextView subtitle = header.findViewById(R.id.menuHeaderSubtitle);
        title.setText(group.name);
        int count = tabManager.countTabsInGroup(group.id);
        subtitle.setText(getResources().getQuantityString(R.plurals.tabs_count, count, count));
        subtitle.setVisibility(View.VISIBLE);
        return header;
    }

    private void showGroupMenu(View anchor, final TabGroup group) {
        final int[] ids = {GROUP_MENU_NEW_TAB, GROUP_MENU_EDIT, GROUP_MENU_DELETE};
        KsDialog.MenuAction[] actions = {
                new KsDialog.MenuAction(R.string.tabs_group_new_tab,
                        R.drawable.ic_add, true).rowHeight(35).fillWidth(),
                new KsDialog.MenuAction(R.string.tabs_group_edit,
                        R.drawable.ic_edit, true).rowHeight(35).fillWidth(),
                new KsDialog.MenuAction(R.string.tabs_group_delete,
                        R.drawable.ic_delete, true).iconOnly().destructive()
        };
        KsDialog.menu(this, 0, ids, actions, new KsDialog.ChoiceAction() {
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
                    case GROUP_MENU_DELETE:
                        confirmDeleteGroup(group);
                        break;
                    default:
                        break;
                }
            }
        }, false, buildGroupMenuHeader(group), null);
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
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[idArray.length];
        for (int i = 0; i < idArray.length; i++) {
            actions[i] = new KsDialog.MenuAction(labels.get(i), icons.get(i), true)
                    .rowHeight(35).fillWidth();
        }
        KsDialog.menu(this, 0, idArray, actions,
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
                }, false, null, null);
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
        int[] ids = new int[closed.size()];
        KsDialog.MenuAction[] actions = new KsDialog.MenuAction[closed.size()];
        for (int i = 0; i < closed.size(); i++) {
            TabManager.ClosedTab item = closed.get(i);
            String label = TextUtils.isEmpty(item.title) ? hostOf(item.url) : item.title;
            ids[i] = i;
            actions[i] = new KsDialog.MenuAction(label, R.drawable.ic_history, true)
                    .rowHeight(35).fillWidth();
        }
        KsDialog.menu(this, R.string.tabs_recently_closed, ids, actions,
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

    private void bindFavicon(final ItemHolder holder, final BrowserTab tab) {
        holder.favicon.setTag(Integer.valueOf(tab.id));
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
        String host = hostOf(tab.url);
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
                if (bitmap == null
                        || !Integer.valueOf(tab.id).equals(holder.favicon.getTag())) {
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
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 4;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public boolean isEnabled(int position) {
            int type = rows.get(position).type;
            return type != TYPE_SECTION && type != TYPE_GROUP_TABS;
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
                    holder.label = convertView.findViewById(R.id.tabSectionLabel);
                    convertView.setTag(holder);
                } else {
                    holder = (SectionHolder) convertView.getTag();
                }
                holder.label.setText(row.label);
                return convertView;
            }

            if (row.type == TYPE_GROUP) {
                final TabGroup group = row.group;
                GroupHolder holder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(TabsActivity.this)
                            .inflate(R.layout.item_tab_group, parent, false);
                    holder = new GroupHolder();
                    holder.chevron = convertView.findViewById(R.id.tabGroupChevron);
                    holder.icon = convertView.findViewById(R.id.tabGroupIcon);
                    holder.name = convertView.findViewById(R.id.tabGroupName);
                    holder.count = convertView.findViewById(R.id.tabGroupCount);
                    holder.more = convertView.findViewById(R.id.tabGroupMore);
                    convertView.setTag(holder);
                } else {
                    holder = (GroupHolder) convertView.getTag();
                }
                holder.name.setText(group.name);
                int count = tabManager.countTabsInGroup(group.id);
                holder.count.setText(getString(R.string.tabs_group_count_badge, count));
                GroupStyle.applyIcon(holder.icon, group.icon, group.color);
                InnerPageStyler.setGroupIconBackground(TabsActivity.this, holder.icon,
                        GroupStyle.softColor(group.color));
                holder.chevron.setImageResource(group.collapsed
                        ? R.drawable.ic_chevron_right : R.drawable.ic_chevron_down);
                holder.more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        TabGroup current = tabManager.findGroup(group.id);
                        if (current != null) {
                            showGroupMenu(view, current);
                        }
                    }
                });
                convertView.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        TabGroup current = tabManager.findGroup(group.id);
                        if (current != null) {
                            tabManager.setGroupCollapsed(current.id, !current.collapsed);
                        }
                    }
                });
                return convertView;
            }

            if (row.type == TYPE_GROUP_TABS) {
                final TabGroup group = row.group;
                final GroupTabsHolder holder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(TabsActivity.this)
                            .inflate(R.layout.item_tab_group_tabs, parent, false);
                    holder = new GroupTabsHolder();
                    holder.scroll = (HorizontalScrollView) convertView.findViewById(
                            R.id.tabGroupScroll);
                    holder.list = (LinearLayout) convertView.findViewById(
                            R.id.tabGroupList);
                    final GroupTabsHolder scrollHolder = holder;
                    holder.scroll.getViewTreeObserver().addOnScrollChangedListener(
                            new ViewTreeObserver.OnScrollChangedListener() {
                                @Override
                                public void onScrollChanged() {
                                    if (scrollHolder.groupId != 0) {
                                        groupScrollPositions.put(
                                                Integer.valueOf(scrollHolder.groupId),
                                                Integer.valueOf(
                                                        scrollHolder.scroll.getScrollX()));
                                    }
                                }
                            });
                    convertView.setTag(holder);
                } else {
                    holder = (GroupTabsHolder) convertView.getTag();
                }
                final List<BrowserTab> groupTabs = row.tabs;
                boolean groupChanged = holder.groupId != group.id;
                Integer savedScroll = null;
                if (groupChanged) {
                    if (holder.groupId != 0) {
                        groupScrollPositions.put(Integer.valueOf(holder.groupId),
                                Integer.valueOf(holder.scroll.getScrollX()));
                    }
                    savedScroll = groupScrollPositions.get(Integer.valueOf(group.id));
                    holder.groupId = 0;
                    holder.list.removeAllViews();
                    holder.cards.clear();
                    holder.scroll.scrollTo(0, 0);
                    holder.groupId = group.id;
                }
                while (holder.cards.size() > groupTabs.size()) {
                    ItemHolder removed = holder.cards.remove(holder.cards.size() - 1);
                    holder.list.removeView(removed.card);
                }
                while (holder.cards.size() < groupTabs.size()) {
                    holder.cards.add(createCardHolder(holder.list, previewHeightPx));
                }
                for (int i = 0; i < groupTabs.size(); i++) {
                    ItemHolder cardHolder = holder.cards.get(i);
                    bindCard(cardHolder, groupTabs.get(i));
                    ViewGroup.LayoutParams params = cardHolder.card.getLayoutParams();
                    if (params instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams cardParams =
                                (LinearLayout.LayoutParams) params;
                        cardParams.width = cardWidthPx;
                        cardParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        cardParams.setMarginStart(0);
                        cardParams.setMarginEnd(i < groupTabs.size() - 1 ? dp(8) : 0);
                        cardParams.topMargin = 0;
                        cardParams.bottomMargin = 0;
                        cardHolder.card.setLayoutParams(cardParams);
                    }
                }
                if (groupChanged) {
                    final int targetScroll = savedScroll == null
                            ? 0 : savedScroll.intValue();
                    final GroupTabsHolder scrollHolder = holder;
                    final int targetGroupId = group.id;
                    holder.scroll.post(new Runnable() {
                        @Override
                        public void run() {
                            if (scrollHolder.groupId == targetGroupId) {
                                scrollHolder.scroll.scrollTo(targetScroll, 0);
                            }
                        }
                    });
                }
                return convertView;
            }

            final BrowserTab firstTab = row.tabs.get(0);
            RowHolder rowHolder;
            if (convertView == null) {
                convertView = LayoutInflater.from(TabsActivity.this)
                        .inflate(R.layout.item_tab_row, parent, false);
                rowHolder = new RowHolder();
                rowHolder.first = createCardHolder(
                        (ViewGroup) convertView.findViewById(R.id.tabCell0));
                rowHolder.second = createCardHolder(
                        (ViewGroup) convertView.findViewById(R.id.tabCell1));
                convertView.setTag(rowHolder);
            } else {
                rowHolder = (RowHolder) convertView.getTag();
            }
            bindCard(rowHolder.first, firstTab);
            if (row.tabs.size() > 1) {
                bindCard(rowHolder.second, row.tabs.get(1));
            } else {
                rowHolder.second.card.setVisibility(View.INVISIBLE);
                rowHolder.second.card.setOnClickListener(null);
                rowHolder.second.card.setOnLongClickListener(null);
            }
            return convertView;
        }
    }

    private ItemHolder createCardHolder(ViewGroup cell) {
        return createCardHolder(cell, previewHeightPx);
    }

    private ItemHolder createCardHolder(ViewGroup cell, int cardPreviewHeightPx) {
        View card = LayoutInflater.from(TabsActivity.this)
                .inflate(R.layout.item_tab, cell, false);
        cell.addView(card);
        ItemHolder holder = new ItemHolder();
        holder.card = card;
        holder.previewWrap = card.findViewById(R.id.tabPreviewWrap);
        holder.previewImage = card.findViewById(R.id.tabPreviewImage);
        holder.previewFallback = card.findViewById(R.id.tabPreviewFallback);
        holder.previewInitial = card.findViewById(R.id.tabPreviewInitial);
        holder.previewHost = card.findViewById(R.id.tabPreviewHost);
        holder.favicon = card.findViewById(R.id.tabFavicon);
        holder.initial = card.findViewById(R.id.tabInitial);
        holder.name = card.findViewById(R.id.tabName);
        holder.url = card.findViewById(R.id.tabUrl);
        holder.audio = card.findViewById(R.id.tabAudio);
        holder.more = card.findViewById(R.id.tabMore);
        ViewGroup.LayoutParams previewParams = holder.previewWrap.getLayoutParams();
        previewParams.height = cardPreviewHeightPx;
        holder.previewWrap.setLayoutParams(previewParams);
        return holder;
    }

    private void bindCard(final ItemHolder holder, final BrowserTab tab) {
        holder.card.setVisibility(View.VISIBLE);
        Bitmap preview = TabPreviewStore.get(tab.id);
        if (preview != null) {
            holder.previewImage.setImageBitmap(preview);
            holder.previewImage.setVisibility(View.VISIBLE);
            holder.previewFallback.setVisibility(View.GONE);
        } else {
            holder.previewImage.setImageDrawable(null);
            holder.previewImage.setVisibility(View.GONE);
            holder.previewFallback.setVisibility(View.VISIBLE);
            holder.previewInitial.setText(initialFor(tab));
            String host = hostOf(tab.url);
            holder.previewHost.setText(TextUtils.isEmpty(host)
                    ? displayName(tab) : host);
        }

        holder.name.setText(displayName(tab));
        if (tab.pinned) {
            android.graphics.drawable.Drawable pin = getDrawable(R.drawable.ic_pin);
            if (pin != null) {
                pin.setBounds(0, 0, dp(12), dp(12));
                pin.setTint(getResources().getColor(R.color.ks_muted));
            }
            holder.name.setCompoundDrawables(pin, null, null, null);
            holder.name.setCompoundDrawablePadding(dp(4));
        } else {
            holder.name.setCompoundDrawables(null, null, null, null);
        }
        holder.url.setText(displayUrl(tab));
        holder.audio.setVisibility(tab.audible || tab.muted ? View.VISIBLE : View.GONE);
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
        boolean active = tab.id == tabManager.getActiveTabId();
        InnerPageStyler.setBackgroundResource(TabsActivity.this, holder.card,
                active ? R.drawable.bg_choice_card_selected
                        : R.drawable.bg_download_item);
        bindFavicon(holder, tab);
        holder.more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                BrowserTab current = tabManager.findTab(tab.id);
                if (current != null) {
                    showTabMenu(view, current);
                }
            }
        });
        holder.card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                BrowserTab current = tabManager.findTab(tab.id);
                if (current != null) {
                    selectTab(current);
                }
            }
        });
        holder.card.setOnLongClickListener(Build.VERSION.SDK_INT >= 24
                ? new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View view) {
                        ClipData data = ClipData.newPlainText("tab",
                                String.valueOf(tab.id));
                        view.startDragAndDrop(data,
                                new View.DragShadowBuilder(view), null, 0);
                        return true;
                    }
                }
                : null);
    }

    private static final class Row {
        final int type;
        final TabGroup group;
        final List<BrowserTab> tabs;
        final String label;

        private Row(int type, TabGroup group, List<BrowserTab> tabs, String label) {
            this.type = type;
            this.group = group;
            this.tabs = tabs;
            this.label = label;
        }

        static Row section(String label) {
            return new Row(TYPE_SECTION, null, null, label);
        }

        static Row group(TabGroup group) {
            return new Row(TYPE_GROUP, group, null, null);
        }

        static Row groupTabs(TabGroup group, List<BrowserTab> tabs) {
            return new Row(TYPE_GROUP_TABS, group, tabs, null);
        }

        static Row tabRow(BrowserTab tab) {
            List<BrowserTab> tabs = new ArrayList<BrowserTab>(2);
            tabs.add(tab);
            return new Row(TYPE_TAB_ROW, null, tabs, null);
        }
    }

    private static final class SectionHolder {
        TextView label;
    }

    private static final class GroupHolder {
        ImageView chevron;
        ImageView icon;
        TextView name;
        TextView count;
        ImageButton more;
    }

    private static final class GroupTabsHolder {
        HorizontalScrollView scroll;
        LinearLayout list;
        int groupId;
        final List<ItemHolder> cards = new ArrayList<ItemHolder>();
    }

    private static final class RowHolder {
        ItemHolder first;
        ItemHolder second;
    }

    private static final class ItemHolder {
        View card;
        View previewWrap;
        ImageView previewImage;
        View previewFallback;
        TextView previewInitial;
        TextView previewHost;
        ImageView favicon;
        TextView initial;
        TextView name;
        TextView url;
        ImageView audio;
        ImageButton more;
    }
}
