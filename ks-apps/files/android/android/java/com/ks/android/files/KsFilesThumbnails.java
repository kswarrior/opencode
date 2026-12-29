package com.ks.android.files;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.os.Build;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Generates small JPEG thumbnails for images/GIFs and the first frame of
 * videos. Results are written to the app's private cache directory so the UI
 * thread only has to load a tiny image.
 */
public final class KsFilesThumbnails {
    private KsFilesThumbnails() {}

    public static boolean create(
            Context context, String inputPath, String outputPath, int maxSize) {
        if (context == null || inputPath == null || outputPath == null || maxSize <= 0) {
            return false;
        }
        Bitmap source = null;
        Bitmap scaled = null;
        try {
            if (isPackage(inputPath)) {
                source = packageIcon(context, inputPath, outputPath, maxSize);
            } else if (isVideo(inputPath)) {
                source = videoFrame(inputPath, maxSize);
            } else {
                source = imageFrame(inputPath, maxSize);
            }
            if (source == null) {
                return false;
            }
            scaled = scaleDown(source, maxSize);
            if (scaled == null) {
                return false;
            }
            File out = new File(outputPath);
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            File tmp = new File(outputPath + ".tmp" + System.nanoTime());
            FileOutputStream stream = null;
            try {
                stream = new FileOutputStream(tmp);
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, stream)) {
                    return false;
                }
                stream.flush();
            } finally {
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (IOException ignored) {}
                }
            }
            if (out.exists() && !out.delete()) {
                tmp.delete();
                return false;
            }
            if (!tmp.renameTo(out)) {
                tmp.delete();
                return false;
            }
            return out.exists() && out.length() > 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (scaled != null && scaled != source) {
                try {
                    scaled.recycle();
                } catch (Throwable ignored) {}
            }
            if (source != null) {
                try {
                    source.recycle();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean isPackage(String path) {
        String lower = path.toLowerCase();
        return lower.endsWith(".apk")
                || lower.endsWith(".apks")
                || lower.endsWith(".apkx")
                || lower.endsWith(".xapk")
                || lower.endsWith(".apkm");
    }

    private static boolean isVideo(String path) {
        String lower = path.toLowerCase();
        int dot = lower.lastIndexOf('.');
        if (dot < 0) {
            return false;
        }
        String ext = lower.substring(dot + 1);
        switch (ext) {
            case "mp4":
            case "mkv":
            case "avi":
            case "mov":
            case "webm":
            case "3gp":
            case "m4v":
            case "flv":
            case "m2ts":
            case "ts":
            case "wmv":
            case "mpg":
            case "mpeg":
                return true;
            default:
                return false;
        }
    }

    private static Bitmap imageFrame(String path, int maxSize) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int width = bounds.outWidth;
        int height = bounds.outHeight;
        if (width <= 0 || height <= 0) {
            return null;
        }
        int sample = 1;
        while (width / (sample * 2) >= maxSize && height / (sample * 2) >= maxSize) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        // For GIFs/WebP this decodes the first frame.
        return BitmapFactory.decodeFile(path, options);
    }

    private static Bitmap videoFrame(String path, int maxSize) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Bitmap frame = ThumbnailUtils.createVideoThumbnail(
                        new File(path), new Size(maxSize, maxSize), null);
                if (frame != null) {
                    return frame;
                }
            } catch (Throwable ignored) {}
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(path);
            Bitmap frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame != null) {
                return frame;
            }
            return retriever.getFrameAtTime();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {}
        }
    }

    private static Bitmap packageIcon(
            Context context, String inputPath, String outputPath, int maxSize) {
        String lower = inputPath.toLowerCase();
        if (lower.endsWith(".apk")) {
            return apkIconBitmap(context, inputPath, maxSize);
        }
        File temp = new File(outputPath + ".pkg.apk");
        try {
            ZipFile zip = new ZipFile(inputPath);
            try {
                ZipEntry base = null;
                ZipEntry anyApk = null;
                ZipEntry iconEntry = null;
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName().toLowerCase();
                    if (name.endsWith(".apk")) {
                        if (name.equals("base.apk")
                                || name.endsWith("/base.apk")
                                || name.endsWith("base-master.apk")) {
                            base = entry;
                            break;
                        }
                        if (anyApk == null
                                && !name.contains("config.")
                                && !name.contains("split_config")) {
                            anyApk = entry;
                        }
                    } else if (iconEntry == null
                            && (name.equals("icon.png")
                                    || name.endsWith("/icon.png")
                                    || name.equals("icon.jpg")
                                    || name.endsWith("/icon.jpg"))) {
                        iconEntry = entry;
                    }
                }
                if (base == null) {
                    base = anyApk;
                }
                if (base != null) {
                    File parent = temp.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    InputStream in = null;
                    FileOutputStream out = null;
                    try {
                        in = zip.getInputStream(base);
                        out = new FileOutputStream(temp);
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                        }
                        out.flush();
                    } finally {
                        if (out != null) {
                            try {
                                out.close();
                            } catch (IOException ignored) {}
                        }
                        if (in != null) {
                            try {
                                in.close();
                            } catch (IOException ignored) {}
                        }
                    }
                    Bitmap bitmap = apkIconBitmap(context, temp.getAbsolutePath(), maxSize);
                    if (bitmap != null) {
                        return bitmap;
                    }
                }
                if (iconEntry != null) {
                    InputStream in = null;
                    try {
                        in = zip.getInputStream(iconEntry);
                        return BitmapFactory.decodeStream(in);
                    } finally {
                        if (in != null) {
                            try {
                                in.close();
                            } catch (IOException ignored) {}
                        }
                    }
                }
            } finally {
                try {
                    zip.close();
                } catch (IOException ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            if (temp.exists()) {
                temp.delete();
            }
        }
        return null;
    }

    private static Bitmap apkIconBitmap(Context context, String apkPath, int maxSize) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_ACTIVITIES);
            if (info == null || info.applicationInfo == null) {
                return null;
            }
            ApplicationInfo appInfo = info.applicationInfo;
            appInfo.sourceDir = apkPath;
            appInfo.publicSourceDir = apkPath;
            Drawable drawable = appInfo.loadIcon(pm);
            if (drawable == null) {
                return null;
            }
            Bitmap bitmap = Bitmap.createBitmap(maxSize, maxSize, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, maxSize, maxSize);
            drawable.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap scaleDown(Bitmap source, int maxSize) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return source;
        }
        if (width <= maxSize && height <= maxSize) {
            return source;
        }
        float scale = Math.min((float) maxSize / width, (float) maxSize / height);
        int newWidth = Math.max(1, Math.round(width * scale));
        int newHeight = Math.max(1, Math.round(height * scale));
        return Bitmap.createScaledBitmap(source, newWidth, newHeight, true);
    }
}
