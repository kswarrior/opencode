package com.ks.android.mcpe.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * App-private KS library for user-supplied worlds, add-ons, and library
 * backups. It never reads or writes Minecraft's private data directory.
 */
final class StorageManager {

    static final String SECTION_WORLDS = "worlds";
    static final String SECTION_ADDONS = "addons";
    static final String SECTION_BACKUPS = "backups";

    private static final String TAG = "KsStorage";
    private static final String ROOT_DIR = "ks_storage";
    private static final String BACKUP_MANIFEST = "manifest.txt";
    private static final long MAX_RESTORE_BYTES = 1024L * 1024L * 1024L;
    private static final int MAX_RESTORE_ENTRIES = 2048;

    private StorageManager() {
    }

    static boolean isSection(String section) {
        return SECTION_WORLDS.equals(section)
                || SECTION_ADDONS.equals(section)
                || SECTION_BACKUPS.equals(section);
    }

    static File root(Context context) {
        return new File(context.getFilesDir(), ROOT_DIR);
    }

    static File sectionDir(Context context, String section) {
        if (!isSection(section)) {
            throw new IllegalArgumentException("Unknown storage section");
        }
        File directory = new File(root(context), section);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w(TAG, "Could not create storage directory " + directory);
        }
        return directory;
    }

    static List<File> list(Context context, String section) {
        File[] files = sectionDir(context, section).listFiles(File::isFile);
        if (files == null || files.length == 0) {
            return new ArrayList<>();
        }
        List<File> result = new ArrayList<>();
        Collections.addAll(result, files);
        result.sort(Comparator.comparingLong(File::lastModified).reversed());
        return result;
    }

    static String importDocument(Context context, Uri uri, String section)
            throws IOException {
        String displayName = displayName(context, uri);
        File destination = uniqueFile(sectionDir(context, section),
                sanitizeName(displayName));
        try (InputStream input = context.getContentResolver().openInputStream(uri);
             OutputStream output = new FileOutputStream(destination)) {
            if (input == null) {
                throw new IOException("Could not open the selected document");
            }
            copy(input, output);
        } catch (Throwable error) {
            destination.delete();
            throw error;
        }
        return destination.getName();
    }

    static void export(File source, ContentResolver resolver, Uri destination)
            throws IOException {
        try (InputStream input = new FileInputStream(source);
             OutputStream output = resolver.openOutputStream(destination)) {
            if (output == null) {
                throw new IOException("Could not open the export destination");
            }
            copy(input, output);
        }
    }

    static File createBackup(Context context) throws IOException {
        String stamp = new SimpleDateFormat(
                "yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File backup = uniqueFile(sectionDir(context, SECTION_BACKUPS),
                "KS-Backup-" + stamp + ".ksbackup");
        try (ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(backup)))) {
            writeText(zip, BACKUP_MANIFEST,
                    "KS MCPL library backup\nformat=1\ncreated=" + stamp + "\n");
            addSection(zip, context, SECTION_WORLDS);
            addSection(zip, context, SECTION_ADDONS);
        } catch (Throwable error) {
            backup.delete();
            throw error;
        }
        return backup;
    }

    static int restoreBackup(Context context, File backup) throws IOException {
        if (backup == null || !backup.isFile()) {
            throw new IOException("Backup file is missing");
        }
        int restored = 0;
        int entries = 0;
        long total = 0L;
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(backup)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_RESTORE_ENTRIES) {
                    throw new IOException("Backup contains too many entries");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.equals("..")
                        || name.contains("../") || name.contains("\u0000")) {
                    continue;
                }
                if (BACKUP_MANIFEST.equals(name) || name.startsWith("__MACOSX/")) {
                    continue;
                }
                String section;
                if (name.startsWith(SECTION_WORLDS + "/")) {
                    section = SECTION_WORLDS;
                } else if (name.startsWith(SECTION_ADDONS + "/")) {
                    section = SECTION_ADDONS;
                } else {
                    continue;
                }
                String leaf = name.substring(name.lastIndexOf('/') + 1);
                if (leaf.isEmpty()) {
                    continue;
                }
                File destination = uniqueFile(sectionDir(context, section),
                        sanitizeName(leaf));
                long copied = 0L;
                try (OutputStream output = new BufferedOutputStream(
                        new FileOutputStream(destination))) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        copied += read;
                        total += read;
                        if (total > MAX_RESTORE_BYTES) {
                            throw new IOException("Backup is too large");
                        }
                        output.write(buffer, 0, read);
                    }
                } catch (Throwable error) {
                    destination.delete();
                    throw error;
                }
                restored++;
            }
        }
        if (restored == 0) {
            throw new IOException("Backup contains no KS library files");
        }
        return restored;
    }

    static boolean delete(File file) {
        if (file == null) {
            return false;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    delete(child);
                }
            }
        }
        return file.delete();
    }

    static String mimeType(File file) {
        String name = file.getName().toLowerCase(Locale.US);
        if (name.endsWith(".zip") || name.endsWith(".ksbackup")
                || name.endsWith(".mcworld") || name.endsWith(".mcaddon")
                || name.endsWith(".mcpack")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    static String formatSize(long bytes) {
        if (bytes < 1024L) {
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
        return String.format(Locale.US, "%.1f GB", value / 1024.0);
    }

    static String formatDate(long time) {
        return new SimpleDateFormat("MMM d, HH:mm", Locale.US)
                .format(new Date(time));
    }

    private static void addSection(ZipOutputStream zip, Context context,
                                   String section) throws IOException {
        for (File file : list(context, section)) {
            ZipEntry entry = new ZipEntry(section + "/" + file.getName());
            entry.setTime(file.lastModified());
            zip.putNextEntry(entry);
            try (InputStream input = new FileInputStream(file)) {
                copy(input, zip);
            }
            zip.closeEntry();
        }
    }

    private static void writeText(ZipOutputStream zip, String name, String text)
            throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void copy(InputStream input, OutputStream output)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    String name = cursor.getString(column);
                    if (name != null && !name.trim().isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not read the document name", error);
        }
        String fallback = uri.getLastPathSegment();
        return fallback == null || fallback.isEmpty() ? "import.dat" : fallback;
    }

    private static synchronized File uniqueFile(File directory, String desired) {
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w(TAG, "Could not create " + directory);
        }
        int dot = desired.lastIndexOf('.');
        String base = dot > 0 ? desired.substring(0, dot) : desired;
        String extension = dot > 0 ? desired.substring(dot) : "";
        if (base.isEmpty()) {
            base = "file";
        }
        File candidate = new File(directory, desired);
        int index = 1;
        while (candidate.exists()) {
            candidate = new File(directory, base + " (" + index + ")" + extension);
            index++;
        }
        return candidate;
    }

    private static String sanitizeName(String input) {
        String name = input == null ? "" : input.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[^A-Za-z0-9._() \\-]", "_")
                .replaceAll("\\s+", " ")
                .trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            return "file";
        }
        if (name.length() > 100) {
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name;
            String extension = dot > 0 ? name.substring(dot) : "";
            if (base.length() > 80) {
                base = base.substring(0, 80);
            }
            name = base + extension;
        }
        return name;
    }
}
