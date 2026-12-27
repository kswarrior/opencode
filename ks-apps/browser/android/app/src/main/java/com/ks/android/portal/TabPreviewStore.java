package com.ks.android.portal;

import android.graphics.Bitmap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * In-memory website previews for the tab switcher. Private tabs are never stored.
 */
final class TabPreviewStore {
    private static final Map<Integer, Bitmap> PREVIEWS = new HashMap<Integer, Bitmap>();

    private TabPreviewStore() {
    }

    static synchronized void put(int tabId, Bitmap bitmap) {
        if (bitmap == null) {
            return;
        }
        PREVIEWS.put(Integer.valueOf(tabId), bitmap);
    }

    static synchronized Bitmap get(int tabId) {
        return PREVIEWS.get(Integer.valueOf(tabId));
    }

    static synchronized void remove(int tabId) {
        PREVIEWS.remove(Integer.valueOf(tabId));
    }

    static synchronized void prune(Set<Integer> liveTabIds) {
        if (liveTabIds == null) {
            PREVIEWS.clear();
            return;
        }
        Set<Integer> stale = new HashSet<Integer>();
        for (Integer id : PREVIEWS.keySet()) {
            if (!liveTabIds.contains(id)) {
                stale.add(id);
            }
        }
        for (Integer id : stale) {
            PREVIEWS.remove(id);
        }
    }

    static synchronized void clear() {
        PREVIEWS.clear();
    }
}
