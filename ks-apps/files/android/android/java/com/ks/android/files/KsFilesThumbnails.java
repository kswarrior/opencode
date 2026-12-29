package com.ks.android.files;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.os.Build;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Generates small JPEG thumbnails for images/GIFs and the first frame of
 * videos. Results are written to the app's private cache directory so the UI
 * thread only has to load a tiny image.
 */
public final class KsFilesThumbnails {
    private KsFilesThumbnails() {}

    public static boolean create(String inputPath, String outputPath, int maxSize) {
        if (inputPath == null || outputPath == null || maxSize <= 0) {
            return false;
        }
        Bitmap source = null;
        Bitmap scaled = null;
        try {
            if (isVideo(inputPath)) {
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
