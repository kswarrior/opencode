package com.ks.android.files;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Read-only content provider used to hand files from shared storage to other
 * apps (open with / share) without exposing a file:// URI.
 *
 * URI format: content://com.ks.android.files.provider/file?path=<encoded absolute path>
 */
public class KsFilesProvider extends ContentProvider {
    private static final String AUTHORITY = "com.ks.android.files.provider";

    @Override
    public boolean onCreate() {
        return true;
    }

    private String[] allowedRoots() {
        java.util.ArrayList<String> roots = new java.util.ArrayList<>();
        try {
            File primary = Environment.getExternalStorageDirectory();
            if (primary != null) {
                roots.add(primary.getCanonicalPath());
            }
        } catch (IOException ignored) {
            // Continue with other roots below.
        }
        // Include removable SD cards / USB storage volumes as well as primary storage.
        try {
            File storage = new File("/storage");
            if (storage.exists()) {
                roots.add(storage.getCanonicalPath());
            }
        } catch (IOException ignored) {
            // Continue with app-private roots below.
        }
        try {
            android.content.Context context = getContext();
            if (context != null) {
                File files = context.getFilesDir();
                if (files != null) {
                    roots.add(files.getCanonicalPath());
                }
                File cache = context.getCacheDir();
                if (cache != null) {
                    roots.add(cache.getCanonicalPath());
                }
                File[] externalDirs = context.getExternalFilesDirs(null);
                if (externalDirs != null) {
                    for (File dir : externalDirs) {
                        if (dir != null) {
                            String path = dir.getCanonicalPath();
                            int marker = path.indexOf("/Android/data/");
                            if (marker > 0) {
                                roots.add(path.substring(0, marker));
                            } else {
                                roots.add(path);
                            }
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // Use whichever roots were resolved successfully.
        }
        return roots.toArray(new String[0]);
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        if (uri == null) {
            throw new FileNotFoundException("Unsupported URI");
        }
        java.util.List<String> segments = uri.getPathSegments();
        if (segments == null || segments.isEmpty() || !"file".equals(segments.get(0))) {
            throw new FileNotFoundException("Unsupported URI");
        }
        String path = uri.getQueryParameter("path");
        if (path == null || path.isEmpty()) {
            throw new FileNotFoundException("Missing path");
        }
        try {
            File file = new File(path);
            String canonical = file.getCanonicalPath();
            boolean allowed = false;
            for (String root : allowedRoots()) {
                if (canonical.equals(root) || canonical.startsWith(root + File.separator)) {
                    allowed = true;
                    break;
                }
            }
            if (!allowed) {
                throw new SecurityException("Path is outside shared storage");
            }
            File canonicalFile = new File(canonical);
            if (!canonicalFile.exists() || !canonicalFile.isFile()) {
                throw new FileNotFoundException("File not found");
            }
            return canonicalFile;
        } catch (IOException e) {
            throw new FileNotFoundException("Invalid path: " + e.getMessage());
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !"r".equals(mode)) {
            throw new FileNotFoundException("Provider is read-only");
        }
        File file = resolveFile(uri);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !"r".equals(mode)) {
            throw new FileNotFoundException("Provider is read-only");
        }
        File file = resolveFile(uri);
        return new AssetFileDescriptor(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                0,
                file.length());
    }

    @Override
    public String getType(Uri uri) {
        try {
            File file = resolveFile(uri);
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < name.length()) {
                String extension = name.substring(dot + 1).toLowerCase();
                // MimeTypeMap does not reliably map APK extensions on every OEM ROM.
                if ("apk".equals(extension) || "apks".equals(extension)
                        || "xapk".equals(extension) || "apkm".equals(extension)) {
                    return "application/vnd.android.package-archive";
                }
                if ("mcpack".equals(extension)) return "application/x-minecraft-pack";
                if ("mcaddon".equals(extension)) return "application/x-minecraft-addon";
                if ("mcworld".equals(extension)) return "application/x-minecraft-world";
                if ("mctemplate".equals(extension)) return "application/x-minecraft-template";
                if ("mcskin".equals(extension)) return "application/x-minecraft-skin";
                if ("modpkg".equals(extension)) return "application/x-minecraft-mod";
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                if (mime != null) {
                    return mime;
                }
            }
        } catch (FileNotFoundException | SecurityException ignored) {
            // Fall through to the generic binary type.
        }
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        File file;
        try {
            file = resolveFile(uri);
        } catch (FileNotFoundException | SecurityException e) {
            return null;
        }
        if (projection == null) {
            projection = new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        }
        String[] columns = new String[projection.length];
        Object[] values = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String column = projection[i];
            columns[i] = column;
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                values[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(column)) {
                values[i] = file.length();
            } else {
                values[i] = null;
            }
        }
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        cursor.addRow(values);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
