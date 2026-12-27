package com.ks.android.portal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Website previews for the tab switcher. Previews are cached in memory and
 * persisted to app-private storage so they survive an app restart. Private
 * tabs are never stored.
 */
final class TabPreviewStore {
    private static final String DIR_NAME = "tab_previews";
    private static final String FILE_PREFIX = "tab_";
    private static final String FILE_SUFFIX = ".jpg";
    private static final int JPEG_QUALITY = 85;
    private static final Map<Integer, Bitmap> PREVIEWS = new HashMap<Integer, Bitmap>();
    private static File previewDir;

    private TabPreviewStore() {
    }

    static synchronized void init(Context context) {
        if (context == null) {
            return;
        }
        File dir = new File(context.getApplicationContext().getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        previewDir = dir;
    }

    static synchronized void put(int tabId, Bitmap bitmap) {
        if (bitmap == null) {
            return;
        }
        PREVIEWS.put(Integer.valueOf(tabId), bitmap);
        saveToDisk(tabId, bitmap);
    }

    static synchronized Bitmap get(int tabId) {
        Integer key = Integer.valueOf(tabId);
        Bitmap cached = PREVIEWS.get(key);
        if (cached != null) {
            return cached;
        }
        Bitmap loaded = loadFromDisk(tabId);
        if (loaded != null) {
            PREVIEWS.put(key, loaded);
        }
        return loaded;
    }

    static synchronized void remove(int tabId) {
        PREVIEWS.remove(Integer.valueOf(tabId));
        File file = previewFile(tabId);
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    static synchronized void prune(Set<Integer> liveTabIds) {
        if (liveTabIds == null) {
            PREVIEWS.clear();
            clearDisk();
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
        if (previewDir == null) {
            return;
        }
        File[] files = previewDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            int id = idFromFileName(file.getName());
            if (id <= 0 || liveTabIds.contains(Integer.valueOf(id))) {
                continue;
            }
            file.delete();
        }
    }

    static synchronized void clear() {
        PREVIEWS.clear();
    }

    private static void saveToDisk(int tabId, Bitmap bitmap) {
        if (previewDir == null || tabId <= 0) {
            return;
        }
        File target = new File(previewDir, fileName(tabId));
        File temp = new File(previewDir, fileName(tabId) + ".tmp");
        FileOutputStream out = null;
        boolean saved = false;
        try {
            out = new FileOutputStream(temp);
            saved = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
            out.flush();
        } catch (Exception ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
        if (!saved) {
            if (temp.exists()) {
                temp.delete();
            }
            return;
        }
        if (target.exists()) {
            target.delete();
        }
        if (!temp.renameTo(target)) {
            temp.delete();
        }
    }

    private static Bitmap loadFromDisk(int tabId) {
        File file = previewFile(tabId);
        if (file == null || !file.exists()) {
            return null;
        }
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static File previewFile(int tabId) {
        if (previewDir == null || tabId <= 0) {
            return null;
        }
        return new File(previewDir, fileName(tabId));
    }

    private static String fileName(int tabId) {
        return FILE_PREFIX + tabId + FILE_SUFFIX;
    }

    private static int idFromFileName(String name) {
        if (name == null || !name.startsWith(FILE_PREFIX) || !name.endsWith(FILE_SUFFIX)) {
            return -1;
        }
        String value = name.substring(FILE_PREFIX.length(),
                name.length() - FILE_SUFFIX.length());
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static void clearDisk() {
        if (previewDir == null) {
            return;
        }
        File[] files = previewDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            file.delete();
        }
    }
}
