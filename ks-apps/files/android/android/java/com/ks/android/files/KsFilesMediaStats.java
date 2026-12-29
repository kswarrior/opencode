package com.ks.android.files;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

/**
 * Reads per-category file sizes from MediaStore, which is maintained by the
 * system and much faster than walking shared storage from the app.
 */
public final class KsFilesMediaStats {
    private KsFilesMediaStats() {}

    public static String getCategorySizes(Context context) {
        long images = 0;
        long videos = 0;
        long audio = 0;
        long files = 0;
        try {
            ContentResolver resolver = context.getContentResolver();
            Uri uri = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    : MediaStore.Files.getContentUri("external");
            String[] projection = new String[] {
                    MediaStore.Files.FileColumns.MEDIA_TYPE,
                    MediaStore.Files.FileColumns.SIZE
            };
            try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
                if (cursor == null) {
                    return "";
                }
                int typeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE);
                int sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE);
                while (cursor.moveToNext()) {
                    if (cursor.isNull(sizeColumn)) {
                        continue;
                    }
                    long size = cursor.getLong(sizeColumn);
                    if (size <= 0) {
                        continue;
                    }
                    int type = cursor.getInt(typeColumn);
                    if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) {
                        images += size;
                    } else if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                        videos += size;
                    } else if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO) {
                        audio += size;
                    } else {
                        files += size;
                    }
                }
            }
        } catch (Throwable ignored) {
            return "";
        }
        return images + "," + videos + "," + audio + "," + files;
    }
}
