package com.ks.android.portal;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class UpdateManager {
    static final String UPDATE_URL =
            "https://raw.githubusercontent.com/kswarrior/opencode/refs/heads/main/"
                    + "ks-apps/browser/android/release/update.json";

    static final String STATE_IDLE = "idle";
    static final String STATE_CHECKING = "checking";
    static final String STATE_AVAILABLE = "available";
    static final String STATE_LATEST = "latest";
    static final String STATE_ERROR = "error";

    static final String ERROR_NO_INFO = "no_info";
    static final String ERROR_NETWORK = "network";
    static final String ERROR_STORAGE = "storage";
    static final String ERROR_CHECKSUM = "checksum";
    static final String ERROR_SIGNATURE = "signature";
    static final String ERROR_BUSY = "busy";
    static final String ERROR_UNKNOWN = "unknown";

    private static final String PREFS = "ks_update";
    private static final String KEY_CACHED_RELEASE = "cached_release";
    private static final long MAX_JSON_BYTES = 512L * 1024L;
    private static final long MAX_CHANGELOG_BYTES = 256L * 1024L;
    private static final int FETCH_CONNECT_TIMEOUT = 15000;
    private static final int FETCH_READ_TIMEOUT = 20000;
    private static final int CHANGELOG_READ_TIMEOUT = 12000;

    interface Listener {
        void onUpdateStateChanged(String state);
    }

    interface CheckCallback {
        void onChecked(String state, ReleaseInfo info);
    }

    interface DownloadCallback {
        void onProgress(int percent);

        void onSuccess(File apkFile, ReleaseInfo info);

        void onError(String errorCode);
    }

    static final class ReleaseInfo {
        int versionCode;
        String versionName = "";
        String apkUrl = "";
        String changelogUrl = "";
        String changelog = "";
        String sha256 = "";
        String publishedAt = "";

        String toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("versionCode", versionCode);
                json.put("versionName", versionName);
                json.put("apkUrl", apkUrl);
                json.put("changelogUrl", changelogUrl);
                json.put("changelog", changelog);
                json.put("sha256", sha256);
                json.put("publishedAt", publishedAt);
            } catch (JSONException ignored) {
            }
            return json.toString();
        }

        static ReleaseInfo fromJson(JSONObject json) throws JSONException {
            ReleaseInfo info = new ReleaseInfo();
            info.versionCode = json.optInt("versionCode", 0);
            info.versionName = json.optString("versionName", "").trim();
            info.apkUrl = resolveUrl(json.optString("apkUrl", "").trim());
            info.changelogUrl = resolveUrl(json.optString("changelogUrl", "").trim());
            info.changelog = json.optString("changelog", "").trim();
            info.sha256 = json.optString("sha256", "").trim();
            info.publishedAt = json.optString("publishedAt", "").trim();
            if (info.versionCode <= 0 && TextUtils.isEmpty(info.versionName)) {
                throw new JSONException("Missing version");
            }
            if (!isWebUrl(info.apkUrl)) {
                throw new JSONException("Missing apkUrl");
            }
            return info;
        }
    }

    private static UpdateManager instance;

    static synchronized UpdateManager getInstance(Context context) {
        if (instance == null) {
            instance = new UpdateManager(context.getApplicationContext());
        }
        return instance;
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Listener> listeners = new CopyOnWriteArrayList<Listener>();
    private final List<CheckCallback> checkCallbacks = new ArrayList<CheckCallback>();
    private final int currentVersionCode;
    private final String currentVersionName;
    private volatile String state = STATE_IDLE;
    private volatile ReleaseInfo latest;
    private volatile boolean checking;
    private volatile boolean downloadInProgress;
    private volatile long lastCheckAt;

    private UpdateManager(Context context) {
        appContext = context;
        currentVersionCode = AppInfo.versionCode(appContext);
        currentVersionName = AppInfo.versionName(appContext);
        SharedPreferences preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cached = preferences.getString(KEY_CACHED_RELEASE, "");
        if (!TextUtils.isEmpty(cached)) {
            try {
                latest = ReleaseInfo.fromJson(new JSONObject(cached));
            } catch (Exception ignored) {
                latest = null;
            }
        }
    }

    void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    String getState() {
        return state;
    }

    ReleaseInfo getLatest() {
        return latest;
    }

    String getCurrentVersionName() {
        return currentVersionName;
    }

    int getCurrentVersionCode() {
        return currentVersionCode;
    }

    boolean isChecking() {
        return checking;
    }

    String getStateJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("state", state);
            json.put("currentVersion", currentVersionName);
            json.put("currentVersionCode", currentVersionCode);
            ReleaseInfo info = latest;
            if (info != null) {
                json.put("latestVersion", info.versionName);
                json.put("latestVersionCode", info.versionCode);
            }
        } catch (JSONException ignored) {
        }
        return json.toString();
    }

    void ensureChecked(long maxAgeMs, CheckCallback callback) {
        boolean needCheck;
        synchronized (this) {
            needCheck = checking
                    || state == STATE_IDLE
                    || state == STATE_ERROR
                    || lastCheckAt <= 0
                    || System.currentTimeMillis() - lastCheckAt >= maxAgeMs;
        }
        if (needCheck) {
            checkForUpdates(callback);
            return;
        }
        if (callback != null) {
            callback.onChecked(state, latest);
        }
    }

    void checkForUpdates(final CheckCallback callback) {
        synchronized (this) {
            if (checking) {
                if (callback != null) {
                    checkCallbacks.add(callback);
                }
                return;
            }
            checking = true;
            state = STATE_CHECKING;
            if (callback != null) {
                checkCallbacks.add(callback);
            }
        }
        notifyStateChanged();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                String fetchedState;
                ReleaseInfo fetchedInfo = null;
                try {
                    ReleaseInfo fetched = fetchRelease();
                    fetchedInfo = fetched;
                    fetchedState = isNewer(fetched, currentVersionCode, currentVersionName)
                            ? STATE_AVAILABLE : STATE_LATEST;
                } catch (IOException exception) {
                    fetchedState = STATE_ERROR;
                } catch (JSONException exception) {
                    fetchedState = STATE_ERROR;
                } catch (RuntimeException exception) {
                    fetchedState = STATE_ERROR;
                }
                final String finalState = fetchedState;
                final ReleaseInfo finalInfo = fetchedInfo;
                final List<CheckCallback> pending;
                synchronized (UpdateManager.this) {
                    checking = false;
                    lastCheckAt = System.currentTimeMillis();
                    state = finalState;
                    if (finalInfo != null) {
                        latest = finalInfo;
                        saveCached(finalInfo);
                    }
                    pending = new ArrayList<CheckCallback>(checkCallbacks);
                    checkCallbacks.clear();
                }
                final ReleaseInfo resultInfo = finalInfo != null ? finalInfo : latest;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        for (Listener listener : listeners) {
                            listener.onUpdateStateChanged(finalState);
                        }
                        for (CheckCallback pendingCallback : pending) {
                            pendingCallback.onChecked(finalState, resultInfo);
                        }
                    }
                });
            }
        });
    }

    void downloadApk(final ReleaseInfo info, final DownloadCallback callback) {
        if (info == null || !isWebUrl(info.apkUrl)) {
            postDownloadError(callback, ERROR_NO_INFO);
            return;
        }
        synchronized (this) {
            if (downloadInProgress) {
                postDownloadError(callback, ERROR_BUSY);
                return;
            }
            downloadInProgress = true;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    File dir = new File(appContext.getCacheDir(), "shared/updates");
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        postDownloadError(callback, ERROR_STORAGE);
                        return;
                    }
                    File target = new File(dir, apkFileName(info));
                    if (target.isFile() && target.length() > 0) {
                        if ((TextUtils.isEmpty(info.sha256)
                                || matchesChecksum(target, info.sha256))
                                && verifyUpdateApk(target)) {
                            postDownloadSuccess(callback, target, info);
                            return;
                        }
                        target.delete();
                    }
                    File[] existing = dir.listFiles();
                    if (existing != null) {
                        for (File file : existing) {
                            if (!file.equals(target) && file.isFile()) {
                                file.delete();
                            }
                        }
                    }
                    File temp = new File(dir, target.getName() + ".part");
                    if (temp.exists()) {
                        temp.delete();
                    }
                    HttpURLConnection connection = null;
                    FileOutputStream output = null;
                    InputStream input = null;
                    boolean success = false;
                    try {
                        URL url = new URL(info.apkUrl);
                        connection = (HttpURLConnection) url.openConnection();
                        connection.setConnectTimeout(15000);
                        connection.setReadTimeout(30000);
                        connection.setInstanceFollowRedirects(true);
                        connection.setUseCaches(false);
                        connection.setRequestProperty("User-Agent", "KSPortal/" + currentVersionName);
                        int code = connection.getResponseCode();
                        if (code != HttpURLConnection.HTTP_OK) {
                            throw new IOException("HTTP " + code);
                        }
                        long total = connection.getContentLength();
                        input = connection.getInputStream();
                        output = new FileOutputStream(temp);
                        byte[] buffer = new byte[16384];
                        long downloaded = 0;
                        int lastPercent = -1;
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            output.write(buffer, 0, read);
                            downloaded += read;
                            if (total > 0) {
                                int percent = (int) Math.min(100, (downloaded * 100L) / total);
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    postDownloadProgress(callback, percent);
                                }
                            } else if ((downloaded & 0x3FFFFL) == 0) {
                                postDownloadProgress(callback, -1);
                            }
                        }
                        output.flush();
                        output.close();
                        output = null;
                        input.close();
                        input = null;
                        if (total > 0 && downloaded != total) {
                            throw new IOException("Incomplete download");
                        }
                        if (!TextUtils.isEmpty(info.sha256)
                                && !matchesChecksum(temp, info.sha256)) {
                            temp.delete();
                            postDownloadError(callback, ERROR_CHECKSUM);
                            return;
                        }
                        if (!temp.renameTo(target)) {
                            target.delete();
                            if (!temp.renameTo(target)) {
                                throw new IOException("Could not move update file");
                            }
                        }
                        if (!verifyUpdateApk(target)) {
                            target.delete();
                            postDownloadError(callback, ERROR_SIGNATURE);
                            return;
                        }
                        success = true;
                        postDownloadSuccess(callback, target, info);
                    } catch (IOException exception) {
                        postDownloadError(callback, ERROR_NETWORK);
                    } catch (RuntimeException exception) {
                        postDownloadError(callback, ERROR_UNKNOWN);
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                        if (output != null) {
                            try {
                                output.close();
                            } catch (IOException ignored) {
                            }
                        }
                        if (connection != null) {
                            connection.disconnect();
                        }
                        if (!success && temp.exists()) {
                            temp.delete();
                        }
                    }
                } finally {
                    synchronized (UpdateManager.this) {
                        downloadInProgress = false;
                    }
                }
            }
        });
    }

    private ReleaseInfo fetchRelease() throws IOException, JSONException {
        String manifest = fetchText(UPDATE_URL, MAX_JSON_BYTES, "application/json",
                FETCH_CONNECT_TIMEOUT, FETCH_READ_TIMEOUT);
        ReleaseInfo info = ReleaseInfo.fromJson(new JSONObject(manifest));
        if (!TextUtils.isEmpty(info.changelogUrl)) {
            try {
                info.changelog = fetchText(info.changelogUrl, MAX_CHANGELOG_BYTES,
                        "text/plain", FETCH_CONNECT_TIMEOUT, CHANGELOG_READ_TIMEOUT).trim();
            } catch (IOException exception) {
                restoreCachedChangelog(info);
            } catch (RuntimeException exception) {
                restoreCachedChangelog(info);
            }
        }
        return info;
    }

    private void restoreCachedChangelog(ReleaseInfo info) {
        ReleaseInfo cached = latest;
        if (cached != null && !TextUtils.isEmpty(cached.changelog)
                && cached.versionCode == info.versionCode
                && TextUtils.equals(cached.versionName, info.versionName)) {
            info.changelog = cached.changelog;
        }
    }

    private String fetchText(String address, long maxBytes, String accept,
                             int connectTimeout, int readTimeout) throws IOException {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            URL url = new URL(address);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("User-Agent", "KSPortal/" + currentVersionName);
            if (!TextUtils.isEmpty(accept)) {
                connection.setRequestProperty("Accept", accept);
            }
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            long total = 0;
            int read;
            while ((read = stream.read(chunk)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Response too large");
                }
                buffer.write(chunk, 0, read);
            }
            return buffer.toString("UTF-8");
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void notifyStateChanged() {
        final String snapshot = state;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (Listener listener : listeners) {
                    listener.onUpdateStateChanged(snapshot);
                }
            }
        });
    }

    private void saveCached(ReleaseInfo info) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_RELEASE, info.toJson())
                .apply();
    }

    private void postDownloadProgress(final DownloadCallback callback, final int percent) {
        if (callback == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onProgress(percent);
            }
        });
    }

    private void postDownloadSuccess(final DownloadCallback callback, final File file,
                                     final ReleaseInfo info) {
        if (callback == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onSuccess(file, info);
            }
        });
    }

    private void postDownloadError(final DownloadCallback callback, final String errorCode) {
        if (callback == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onError(errorCode);
            }
        });
    }

    private static String apkFileName(ReleaseInfo info) {
        String version = TextUtils.isEmpty(info.versionName)
                ? String.valueOf(info.versionCode) : info.versionName;
        version = version.replaceAll("[^A-Za-z0-9._-]", "_");
        return "ks-portal-" + version + ".apk";
    }

    private static boolean matchesChecksum(File file, String expected) {
        String actual = sha256(file);
        return actual != null && expected != null
                && actual.equalsIgnoreCase(expected.trim());
    }

    private boolean verifyUpdateApk(File file) {
        try {
            PackageManager manager = appContext.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo archive = manager.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            if (archive == null
                    || !appContext.getPackageName().equals(archive.packageName)) {
                return false;
            }
            long archiveVersion = Build.VERSION.SDK_INT >= 28
                    ? archive.getLongVersionCode() : archive.versionCode;
            if (archiveVersion < currentVersionCode) {
                return false;
            }
            PackageInfo current = manager.getPackageInfo(
                    appContext.getPackageName(), flags);
            Set<String> currentSigners = signerDigests(current);
            Set<String> archiveSigners = signerDigests(archive);
            return !currentSigners.isEmpty() && currentSigners.equals(archiveSigners);
        } catch (Exception exception) {
            return false;
        }
    }

    private static Set<String> signerDigests(PackageInfo info) {
        Set<String> result = new HashSet<String>();
        if (info == null) {
            return result;
        }
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo != null) {
                signatures = info.signingInfo.getApkContentsSigners();
                if (signatures == null || signatures.length == 0) {
                    signatures = info.signingInfo.getSigningCertificateHistory();
                }
            }
        } else {
            signatures = info.signatures;
        }
        if (signatures != null) {
            for (Signature signature : signatures) {
                if (signature == null) {
                    continue;
                }
                String digest = sha256(signature.toByteArray());
                if (digest != null) {
                    result.add(digest);
                }
            }
        }
        return result;
    }

    private static String sha256(File file) {
        FileInputStream input = null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            input = new FileInputStream(file);
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return hex(digest.digest());
        } catch (IOException exception) {
            return null;
        } catch (NoSuchAlgorithmException exception) {
            return null;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return hex(digest.digest(data));
        } catch (NoSuchAlgorithmException exception) {
            return null;
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            hex.append(String.format(Locale.US, "%02x", bytes[i] & 0xFF));
        }
        return hex.toString();
    }

    private static boolean isWebUrl(String value) {
        if (TextUtils.isEmpty(value)) {
            return false;
        }
        String lower = value.toLowerCase(Locale.US);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String resolveUrl(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        if (isWebUrl(raw)) {
            return raw;
        }
        try {
            return new URL(new URL(UPDATE_URL), raw).toString();
        } catch (IOException exception) {
            return "";
        }
    }

    static boolean isNewer(ReleaseInfo info, int currentCode, String currentName) {
        if (info == null) {
            return false;
        }
        if (info.versionCode > 0 && currentCode > 0) {
            return info.versionCode > currentCode;
        }
        return compareVersions(info.versionName, currentName) > 0;
    }

    private static int compareVersions(String first, String second) {
        int[] a = versionParts(first);
        int[] b = versionParts(second);
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int left = i < a.length ? a[i] : 0;
            int right = i < b.length ? b[i] : 0;
            if (left != right) {
                return left > right ? 1 : -1;
            }
        }
        return 0;
    }

    private static int[] versionParts(String value) {
        if (TextUtils.isEmpty(value)) {
            return new int[0];
        }
        String[] tokens = value.trim().split("\\.");
        int[] parts = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            String digits = tokens[i].replaceAll("[^0-9].*$", "");
            try {
                parts[i] = Integer.parseInt(digits);
            } catch (NumberFormatException exception) {
                parts[i] = 0;
            }
        }
        return parts;
    }
}
