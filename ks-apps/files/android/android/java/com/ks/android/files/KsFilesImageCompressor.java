package com.ks.android.files;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Re-encodes a single image to JPEG, PNG or WebP with a chosen quality and
 * optional maximum dimension. EXIF orientation is applied and metadata is
 * stripped as a side effect of decoding/re-encoding.
 */
public final class KsFilesImageCompressor {
    public static final int FORMAT_JPEG = 1;
    public static final int FORMAT_PNG = 2;
    public static final int FORMAT_WEBP = 3;

    private static final int SMART_MIN_QUALITY = 30;
    private static final int SMART_MAX_ROUNDS = 12;

    private KsFilesImageCompressor() {}

    /**
     * Returns the device's total physical RAM in bytes, or 0 when unavailable.
     * Used to cap parallel compression workers safely.
     */
    public static long totalRamBytes(Context context) {
        if (context == null) {
            return 0L;
        }
        try {
            ActivityManager manager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) {
                return 0L;
            }
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return info.totalMem;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /**
     * Returns null on success, or a user-readable error message on failure.
     * Output is written atomically-ish through a sibling temporary file.
     *
     * When {@code targetBytes} is greater than zero, smart compression lowers
     * quality and, if necessary, resolution until the encoded file fits under
     * the target while keeping the highest quality that still meets it.
     */
    public static String compress(
            String inputPath,
            String outputPath,
            int format,
            int quality,
            int maxDimension,
            long targetBytes) {
        if (inputPath == null || outputPath == null) {
            return "Missing image path";
        }
        File input = new File(inputPath);
        if (!input.exists() || !input.isFile()) {
            return "Image no longer exists";
        }
        Bitmap bitmap = null;
        Bitmap oriented = null;
        Bitmap flattened = null;
        Bitmap scaled = null;
        File temp = new File(outputPath + ".tmp" + System.nanoTime());
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(inputPath, bounds);
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            if (width <= 0 || height <= 0) {
                return "Unsupported or corrupt image";
            }

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            if (maxDimension > 0) {
                int longest = Math.max(width, height);
                int sample = 1;
                while (longest / (sample * 2) >= maxDimension) {
                    sample *= 2;
                }
                options.inSampleSize = sample;
            }
            bitmap = BitmapFactory.decodeFile(inputPath, options);
            if (bitmap == null) {
                return "Couldn't decode image";
            }

            Matrix matrix = new Matrix();
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                ExifInterface exif = new ExifInterface(inputPath);
                orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (Throwable ignored) {
                // Orientation metadata is optional.
            }
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    matrix.postRotate(90f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    matrix.postRotate(180f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    matrix.postRotate(270f);
                    break;
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    matrix.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    matrix.postScale(1f, -1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.postRotate(90f);
                    matrix.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.postRotate(270f);
                    matrix.postScale(-1f, 1f);
                    break;
                default:
                    break;
            }

            if (maxDimension > 0) {
                int longest = Math.max(bitmap.getWidth(), bitmap.getHeight());
                if (longest > maxDimension) {
                    float scale = (float) maxDimension / (float) longest;
                    matrix.postScale(scale, scale);
                }
            }

            oriented = matrix.isIdentity()
                    ? bitmap
                    : Bitmap.createBitmap(
                            bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);

            Bitmap working = oriented;
            if (format == FORMAT_JPEG && oriented.hasAlpha()) {
                flattened = Bitmap.createBitmap(
                        oriented.getWidth(), oriented.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(flattened);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(oriented, 0f, 0f, null);
                working = flattened;
            }

            Bitmap.CompressFormat compressFormat = compressFormatFor(format);
            int effectiveQuality = Math.max(1, Math.min(100, quality));
            if (compressFormat == Bitmap.CompressFormat.PNG) {
                effectiveQuality = 100;
            }

            File parent = temp.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }

            if (targetBytes > 0) {
                // Never let smart mode write something larger than the source.
                long sourceCap = Math.max(input.length() * 95L / 100L, 1L);
                long target = Math.min(targetBytes, sourceCap);
                Bitmap current = working;
                int chosenQuality = effectiveQuality;
                boolean withinTarget = false;

                for (int round = 0; round < SMART_MAX_ROUNDS; round++) {
                    long sizeMax = encodeToFile(current, compressFormat, effectiveQuality, temp);
                    if (sizeMax <= 0) {
                        return "Couldn't encode image";
                    }
                    if (sizeMax <= target) {
                        chosenQuality = effectiveQuality;
                        withinTarget = true;
                        break;
                    }

                    if (compressFormat == Bitmap.CompressFormat.PNG) {
                        chosenQuality = 100;
                        if (current.getWidth() <= 64 && current.getHeight() <= 64) {
                            withinTarget = true;
                            break;
                        }
                        double factor = Math.sqrt((double) target / (double) sizeMax) * 0.95;
                        factor = Math.max(0.2, Math.min(0.85, factor));
                        int nextWidth = Math.max(1, (int) Math.round(current.getWidth() * factor));
                        int nextHeight = Math.max(1, (int) Math.round(current.getHeight() * factor));
                        if (nextWidth == current.getWidth() && nextHeight == current.getHeight()) {
                            withinTarget = true;
                            break;
                        }
                        Bitmap previousScaled = scaled;
                        scaled = Bitmap.createScaledBitmap(current, nextWidth, nextHeight, true);
                        if (previousScaled != null && previousScaled != scaled) {
                            try { previousScaled.recycle(); } catch (Throwable ignored) {}
                        }
                        current = scaled;
                        continue;
                    }

                    int lowQuality = Math.min(SMART_MIN_QUALITY, effectiveQuality);
                    long sizeMin = encodeToFile(current, compressFormat, lowQuality, temp);
                    if (sizeMin <= 0) {
                        return "Couldn't encode image";
                    }
                    if (sizeMin <= target) {
                        int low = lowQuality;
                        int high = effectiveQuality;
                        int best = lowQuality;
                        while (low <= high) {
                            int mid = (low + high) >>> 1;
                            long size = encodeToFile(current, compressFormat, mid, temp);
                            if (size <= 0) {
                                return "Couldn't encode image";
                            }
                            if (size <= target) {
                                best = mid;
                                low = mid + 1;
                            } else {
                                high = mid - 1;
                            }
                        }
                        chosenQuality = best;
                        withinTarget = true;
                        break;
                    }

                    if (current.getWidth() <= 64 && current.getHeight() <= 64) {
                        // Can't reduce dimensions any further; best effort at lowest quality.
                        chosenQuality = lowQuality;
                        withinTarget = true;
                        break;
                    }
                    double factor = Math.sqrt((double) target / (double) sizeMin) * 0.92;
                    factor = Math.max(0.2, Math.min(0.85, factor));
                    int nextWidth = Math.max(1, (int) Math.round(current.getWidth() * factor));
                    int nextHeight = Math.max(1, (int) Math.round(current.getHeight() * factor));
                    if (nextWidth == current.getWidth() && nextHeight == current.getHeight()) {
                        chosenQuality = lowQuality;
                        withinTarget = true;
                        break;
                    }
                    Bitmap previousScaled = scaled;
                    scaled = Bitmap.createScaledBitmap(current, nextWidth, nextHeight, true);
                    if (previousScaled != null && previousScaled != scaled) {
                        try { previousScaled.recycle(); } catch (Throwable ignored) {}
                    }
                    current = scaled;
                }
                if (!withinTarget) {
                    chosenQuality = compressFormat == Bitmap.CompressFormat.PNG
                            ? 100
                            : Math.min(SMART_MIN_QUALITY, effectiveQuality);
                }
                long finalSize = encodeToFile(current, compressFormat, chosenQuality, temp);
                if (finalSize <= 0) {
                    return "Couldn't encode image";
                }
            } else {
                long finalSize = encodeToFile(working, compressFormat, effectiveQuality, temp);
                if (finalSize <= 0) {
                    return "Couldn't encode image";
                }
            }

            if (!temp.exists() || temp.length() <= 0) {
                temp.delete();
                return "Couldn't encode image";
            }

            File output = new File(outputPath);
            if (output.exists() && !output.delete()) {
                temp.delete();
                return "Couldn't replace output file";
            }
            if (!temp.renameTo(output)) {
                temp.delete();
                return "Couldn't save compressed image";
            }
            return null;
        } catch (OutOfMemoryError e) {
            temp.delete();
            return "Image is too large to process";
        } catch (Throwable e) {
            temp.delete();
            return "Couldn't compress image: " + e.getMessage();
        } finally {
            if (scaled != null) {
                try { scaled.recycle(); } catch (Throwable ignored) {}
            }
            if (flattened != null) {
                try { flattened.recycle(); } catch (Throwable ignored) {}
            }
            if (oriented != null && oriented != bitmap) {
                try { oriented.recycle(); } catch (Throwable ignored) {}
            }
            if (bitmap != null) {
                try { bitmap.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private static Bitmap.CompressFormat compressFormatFor(int format) {
        if (format == FORMAT_PNG) {
            return Bitmap.CompressFormat.PNG;
        }
        if (format == FORMAT_WEBP) {
            if (Build.VERSION.SDK_INT >= 30) {
                return Bitmap.CompressFormat.WEBP_LOSSY;
            }
            return Bitmap.CompressFormat.WEBP;
        }
        return Bitmap.CompressFormat.JPEG;
    }

    private static long encodeToFile(
            Bitmap bitmap,
            Bitmap.CompressFormat format,
            int quality,
            File file) throws IOException {
        FileOutputStream stream = new FileOutputStream(file);
        try {
            if (!bitmap.compress(format, quality, stream)) {
                return -1;
            }
            stream.flush();
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {}
        }
        return file.length();
    }
}
