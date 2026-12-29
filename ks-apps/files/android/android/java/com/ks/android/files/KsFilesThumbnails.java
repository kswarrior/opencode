package com.ks.android.files;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.util.Size;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Generates small JPEG thumbnails/icons for file types that carry one:
 * images/GIFs, video first frames, APK/bundle launcher icons, audio album art,
 * PDF first pages, EPUB/CBZ/MOBI/FB2 covers and Office/ODF embedded previews.
 * Results are written to the app's private cache directory so the UI thread
 * only has to load a tiny image.
 */
public final class KsFilesThumbnails {
    private static final int MAX_ZIP_ENTRY_BYTES = 64 * 1024 * 1024;
    private static final int MAX_XML_ENTRY_BYTES = 8 * 1024 * 1024;
    private static final Pattern ITEM_TAG =
            Pattern.compile("<item\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_TAG =
            Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROOTFILE_TAG =
            Pattern.compile("<rootfile\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMAGE_TAG =
            Pattern.compile("<image\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern BINARY_TAG =
            Pattern.compile("<binary\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private KsFilesThumbnails() {}

    public static boolean create(
            Context context, String inputPath, String outputPath, int maxSize) {
        if (context == null || inputPath == null || outputPath == null || maxSize <= 0) {
            return false;
        }
        Bitmap source = null;
        Bitmap scaled = null;
        try {
            String ext = extension(inputPath);
            if (isPackageExt(ext)) {
                source = packageIcon(context, inputPath, outputPath, maxSize);
            } else if (isVideoExt(ext)) {
                source = videoFrame(inputPath, maxSize);
            } else if (isImageExt(ext)) {
                source = imageFrame(inputPath, maxSize);
            } else if (isAudioExt(ext)) {
                source = audioCover(inputPath, maxSize);
            } else if (ext.equals("pdf")) {
                source = pdfCover(inputPath, maxSize);
            } else if (ext.equals("epub")) {
                source = epubCover(inputPath, maxSize);
            } else if (ext.equals("cbz")) {
                source = zipFirstImage(inputPath, maxSize);
            } else if (isOoxmlExt(ext)) {
                source = zipNamedImage(inputPath, maxSize,
                        "docProps/thumbnail.jpeg",
                        "docProps/thumbnail.jpg",
                        "docProps/thumbnail.png");
            } else if (isOdfExt(ext)) {
                source = zipNamedImage(inputPath, maxSize,
                        "Thumbnails/thumbnail.png",
                        "Thumbnails/thumbnail.jpg",
                        "Thumbnails/thumbnail.jpeg");
            } else if (isMobiExt(ext)) {
                source = mobiCover(inputPath, maxSize);
            } else if (ext.equals("fb2")) {
                source = fb2Cover(inputPath, maxSize);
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

    private static String extension(String path) {
        String lower = path.toLowerCase(Locale.US);
        int slash = lower.lastIndexOf('/');
        int dot = lower.lastIndexOf('.');
        if (dot <= slash || dot < 0 || dot + 1 >= lower.length()) {
            return "";
        }
        return lower.substring(dot + 1);
    }

    private static boolean isPackageExt(String ext) {
        return ext.equals("apk")
                || ext.equals("apks")
                || ext.equals("apkx")
                || ext.equals("xapk")
                || ext.equals("apkm");
    }

    private static boolean isVideoExt(String ext) {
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

    private static boolean isImageExt(String ext) {
        switch (ext) {
            case "jpg":
            case "jpeg":
            case "jfif":
            case "png":
            case "gif":
            case "webp":
            case "bmp":
            case "heic":
            case "heif":
            case "avif":
            case "ico":
                return true;
            default:
                return false;
        }
    }

    private static boolean isAudioExt(String ext) {
        switch (ext) {
            case "mp3":
            case "m4a":
            case "m4b":
            case "flac":
            case "ogg":
            case "opus":
            case "wav":
            case "aac":
            case "wma":
            case "amr":
                return true;
            default:
                return false;
        }
    }

    private static boolean isOoxmlExt(String ext) {
        return ext.equals("docx")
                || ext.equals("xlsx")
                || ext.equals("pptx")
                || ext.equals("docm")
                || ext.equals("xlsm")
                || ext.equals("pptm");
    }

    private static boolean isOdfExt(String ext) {
        return ext.equals("odt")
                || ext.equals("ods")
                || ext.equals("odp")
                || ext.equals("odg");
    }

    private static boolean isMobiExt(String ext) {
        return ext.equals("mobi")
                || ext.equals("azw")
                || ext.equals("azw3")
                || ext.equals("prc");
    }

    private static int sampleSize(int width, int height, int maxSize) {
        int sample = 1;
        int longest = Math.max(width, height);
        while (longest / (sample * 2) >= maxSize) {
            sample *= 2;
        }
        return sample;
    }

    private static Bitmap decodeBytes(byte[] data, int maxSize) {
        if (data == null || data.length == 0) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            if (width <= 0 || height <= 0) {
                return null;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(width, height, maxSize);
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeByteArray(data, 0, data.length, options);
        } catch (Throwable ignored) {
            return null;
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
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(width, height, maxSize);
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

    private static Bitmap audioCover(String path, int maxSize) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(path);
            byte[] art = retriever.getEmbeddedPicture();
            if (art == null || art.length == 0) {
                return null;
            }
            return decodeBytes(art, maxSize);
        } catch (Throwable ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {}
        }
    }

    private static Bitmap pdfCover(String path, int maxSize) {
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
        PdfRenderer.Page page = null;
        try {
            descriptor = ParcelFileDescriptor.open(
                    new File(path), ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
            if (renderer.getPageCount() <= 0) {
                return null;
            }
            page = renderer.openPage(0);
            int width = page.getWidth();
            int height = page.getHeight();
            if (width <= 0 || height <= 0) {
                return null;
            }
            float scale = Math.min((float) maxSize / width, (float) maxSize / height);
            int targetWidth = Math.max(1, Math.round(width * scale));
            int targetHeight = Math.max(1, Math.round(height * scale));
            Bitmap bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (page != null) {
                try {
                    page.close();
                } catch (Throwable ignored) {}
            }
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Throwable ignored) {}
            }
            if (descriptor != null) {
                try {
                    descriptor.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    // ---------------------------------------------------------------- ZIP helpers

    private static ZipEntry findEntry(ZipFile zip, String name) {
        if (name == null) {
            return null;
        }
        ZipEntry direct = zip.getEntry(name);
        if (direct != null) {
            return direct;
        }
        String wanted = name.toLowerCase(Locale.US);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.getName().toLowerCase(Locale.US).equals(wanted)) {
                return entry;
            }
        }
        return null;
    }

    private static byte[] readZipEntry(ZipFile zip, ZipEntry entry, int maxBytes) {
        if (entry == null) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > maxBytes) {
                    return null;
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {}
            }
        }
    }

    private static Bitmap decodeEntry(ZipFile zip, ZipEntry entry, int maxSize) {
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        if (entry.getSize() > MAX_ZIP_ENTRY_BYTES) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, bounds);
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            if (width <= 0 || height <= 0) {
                return null;
            }
            closeQuietly(in);
            in = zip.getInputStream(entry);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(width, height, maxSize);
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, options);
        } catch (Throwable ignored) {
            return null;
        } finally {
            closeQuietly(in);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {}
        }
    }

    private static Bitmap zipNamedImage(String path, int maxSize, String... names) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(path);
            for (String name : names) {
                ZipEntry entry = findEntry(zip, name);
                if (entry != null) {
                    Bitmap bitmap = decodeEntry(zip, entry, maxSize);
                    if (bitmap != null) {
                        return bitmap;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {}
            }
        }
        return null;
    }

    private static Bitmap zipFirstImage(String path, int maxSize) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(path);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String lower = entry.getName().toLowerCase(Locale.US);
                if (lower.startsWith("__macosx/")
                        || lower.startsWith(".")
                        || lower.contains("/.")) {
                    continue;
                }
                if (isImageExt(extension(lower))) {
                    Bitmap bitmap = decodeEntry(zip, entry, maxSize);
                    if (bitmap != null) {
                        return bitmap;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {}
            }
        }
        return null;
    }

    private static String dirname(String zipPath) {
        int slash = zipPath.lastIndexOf('/');
        if (slash <= 0) {
            return "";
        }
        return zipPath.substring(0, slash);
    }

    private static String resolveZipPath(String baseDir, String href) {
        try {
            href = Uri.decode(href);
        } catch (Throwable ignored) {}
        int hash = href.indexOf('#');
        if (hash >= 0) {
            href = href.substring(0, hash);
        }
        int query = href.indexOf('?');
        if (query >= 0) {
            href = href.substring(0, query);
        }
        String combined;
        if (href.startsWith("/")) {
            combined = href.substring(1);
        } else if (baseDir == null || baseDir.isEmpty()) {
            combined = href;
        } else {
            combined = baseDir + "/" + href;
        }
        String[] parts = combined.split("/");
        List<String> clean = new ArrayList<String>();
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (!clean.isEmpty()) {
                    clean.remove(clean.size() - 1);
                }
            } else {
                clean.add(part);
            }
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) {
                builder.append('/');
            }
            builder.append(clean.get(i));
        }
        return builder.toString();
    }

    private static String attrValue(String tag, String name) {
        return attrValueInternal(tag, name, false);
    }

    private static String attrValueLoose(String tag, String name) {
        return attrValueInternal(tag, name, true);
    }

    private static String attrValueInternal(String tag, String name, boolean allowNamespace) {
        if (tag == null || name == null) {
            return null;
        }
        int from = 0;
        int length = tag.length();
        while (from < length) {
            int index = tag.indexOf(name, from);
            if (index < 0) {
                return null;
            }
            from = index + name.length();
            if (index == 0) {
                continue;
            }
            char before = tag.charAt(index - 1);
            if (!Character.isWhitespace(before) && !(allowNamespace && before == ':')) {
                continue;
            }
            int cursor = index + name.length();
            while (cursor < length && Character.isWhitespace(tag.charAt(cursor))) {
                cursor++;
            }
            if (cursor >= length || tag.charAt(cursor) != '=') {
                continue;
            }
            cursor++;
            while (cursor < length && Character.isWhitespace(tag.charAt(cursor))) {
                cursor++;
            }
            if (cursor >= length) {
                return null;
            }
            char quote = tag.charAt(cursor);
            if (quote != '"' && quote != '\'') {
                continue;
            }
            int end = tag.indexOf(quote, cursor + 1);
            if (end < 0) {
                return null;
            }
            return tag.substring(cursor + 1, end);
        }
        return null;
    }

    private static boolean containsCaseInsensitive(String haystack, String needle) {
        return haystack != null
                && haystack.toLowerCase(Locale.US).contains(needle.toLowerCase(Locale.US));
    }

    // ------------------------------------------------------------- E-book covers

    private static Bitmap epubCover(String path, int maxSize) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(path);
            String opfPath = null;
            ZipEntry container = findEntry(zip, "META-INF/container.xml");
            if (container != null) {
                byte[] data = readZipEntry(zip, container, 1024 * 1024);
                if (data != null) {
                    String xml = new String(data, StandardCharsets.UTF_8);
                    Matcher rootMatcher = ROOTFILE_TAG.matcher(xml);
                    if (rootMatcher.find()) {
                        opfPath = attrValue(rootMatcher.group(), "full-path");
                    }
                }
            }
            if (opfPath != null && !opfPath.isEmpty()) {
                ZipEntry opfEntry = findEntry(zip, opfPath);
                byte[] data = readZipEntry(zip, opfEntry, MAX_XML_ENTRY_BYTES);
                if (data != null) {
                    String opf = new String(data, StandardCharsets.UTF_8);
                    String baseDir = dirname(opfPath);
                    String metaCoverId = null;
                    Matcher metaMatcher = META_TAG.matcher(opf);
                    while (metaMatcher.find()) {
                        String tag = metaMatcher.group();
                        String name = attrValue(tag, "name");
                        if (name != null && name.equalsIgnoreCase("cover")) {
                            metaCoverId = attrValue(tag, "content");
                        }
                    }
                    String epub3Cover = null;
                    String metaCover = null;
                    List<String> coverNames = new ArrayList<String>();
                    Matcher itemMatcher = ITEM_TAG.matcher(opf);
                    while (itemMatcher.find()) {
                        String tag = itemMatcher.group();
                        String href = attrValue(tag, "href");
                        if (href == null || href.isEmpty()) {
                            continue;
                        }
                        String id = attrValue(tag, "id");
                        String properties = attrValue(tag, "properties");
                        String mediaType = attrValue(tag, "media-type");
                        boolean image = mediaType != null
                                ? mediaType.toLowerCase(Locale.US).startsWith("image/")
                                : isImageExt(extension(href));
                        if (!image) {
                            continue;
                        }
                        if (epub3Cover == null && properties != null
                                && containsCaseInsensitive(properties, "cover-image")) {
                            epub3Cover = href;
                        }
                        if (metaCover == null && metaCoverId != null
                                && metaCoverId.equals(id)) {
                            metaCover = href;
                        }
                        if (containsCaseInsensitive(href, "cover")) {
                            coverNames.add(href);
                        }
                    }
                    if (epub3Cover != null) {
                        Bitmap bitmap = decodeZipPath(zip, baseDir, epub3Cover, maxSize);
                        if (bitmap != null) {
                            return bitmap;
                        }
                    }
                    if (metaCover != null) {
                        Bitmap bitmap = decodeZipPath(zip, baseDir, metaCover, maxSize);
                        if (bitmap != null) {
                            return bitmap;
                        }
                    }
                    for (String href : coverNames) {
                        Bitmap bitmap = decodeZipPath(zip, baseDir, href, maxSize);
                        if (bitmap != null) {
                            return bitmap;
                        }
                    }
                }
            }
            // Fallback: look for a cover-named image, then the first image in the book.
            ZipEntry firstImage = null;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String lower = entry.getName().toLowerCase(Locale.US);
                if (lower.startsWith("__macosx/")
                        || lower.startsWith(".")
                        || lower.contains("/.")) {
                    continue;
                }
                if (!isImageExt(extension(lower))) {
                    continue;
                }
                if (lower.contains("cover")) {
                    Bitmap bitmap = decodeEntry(zip, entry, maxSize);
                    if (bitmap != null) {
                        return bitmap;
                    }
                } else if (firstImage == null) {
                    firstImage = entry;
                }
            }
            if (firstImage != null) {
                return decodeEntry(zip, firstImage, maxSize);
            }
        } catch (Throwable ignored) {
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {}
            }
        }
        return null;
    }

    private static Bitmap decodeZipPath(ZipFile zip, String baseDir, String href, int maxSize) {
        String resolved = resolveZipPath(baseDir, href);
        ZipEntry entry = findEntry(zip, resolved);
        return decodeEntry(zip, entry, maxSize);
    }

    private static long readU32LE(byte[] data, int offset) {
        return (data[offset] & 0xFFL)
                | ((data[offset + 1] & 0xFFL) << 8)
                | ((data[offset + 2] & 0xFFL) << 16)
                | ((data[offset + 3] & 0xFFL) << 24);
    }

    private static int readU16BE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long readU32BE(byte[] data, int offset) {
        return ((data[offset] & 0xFFL) << 24)
                | ((data[offset + 1] & 0xFFL) << 16)
                | ((data[offset + 2] & 0xFFL) << 8)
                | (data[offset + 3] & 0xFFL);
    }

    private static boolean matches(byte[] data, int offset, String ascii) {
        if (offset < 0 || offset + ascii.length() > data.length) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if ((data[offset + i] & 0xFF) != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static Bitmap mobiCover(String path, int maxSize) {
        RandomAccessFile file = null;
        try {
            file = new RandomAccessFile(path, "r");
            byte[] header = new byte[78];
            file.readFully(header);
            int recordCount = readU16BE(header, 76);
            if (recordCount <= 0 || recordCount > 500000) {
                return null;
            }
            long[] offsets = new long[recordCount];
            byte[] recordInfo = new byte[8];
            for (int i = 0; i < recordCount; i++) {
                file.readFully(recordInfo);
                offsets[i] = readU32BE(recordInfo, 0);
            }
            if (offsets[0] <= 0 || offsets[0] >= file.length()) {
                return null;
            }
            long end0 = recordCount > 1 ? offsets[1] : file.length();
            long length0 = end0 - offsets[0];
            if (length0 <= 0) {
                return null;
            }
            int readLength = (int) Math.min(length0, 4 * 1024 * 1024);
            byte[] record0 = new byte[readLength];
            file.seek(offsets[0]);
            file.readFully(record0);

            int mobiStart = -1;
            for (int i = 12; i <= 64 && i + 4 <= record0.length; i++) {
                if (matches(record0, i, "MOBI")) {
                    mobiStart = i;
                    break;
                }
            }
            if (mobiStart < 0 || mobiStart + 116 > record0.length) {
                return null;
            }
            long mobiHeaderLength = readU32LE(record0, mobiStart + 4);
            long firstImage = readU32LE(record0, mobiStart + 92);
            long exthFlags = readU32LE(record0, mobiStart + 112);
            if ((exthFlags & 0x40) == 0) {
                return null;
            }
            if (firstImage < 0 || firstImage >= recordCount) {
                return null;
            }
            long exthOffsetLong = mobiStart + mobiHeaderLength;
            if (exthOffsetLong < 0 || exthOffsetLong + 12 > record0.length) {
                return null;
            }
            int exthOffset = (int) exthOffsetLong;
            if (!matches(record0, exthOffset, "EXTH")) {
                return null;
            }
            long exthLength = readU32LE(record0, exthOffset + 4);
            long exthCount = readU32LE(record0, exthOffset + 8);
            if (exthLength < 12) {
                return null;
            }
            int exthEnd = (int) Math.min(record0.length, exthOffset + exthLength);
            int cursor = exthOffset + 12;
            long coverOffset = -1;
            long thumbOffset = -1;
            for (long i = 0; i < exthCount && cursor + 8 <= exthEnd; i++) {
                long type = readU32LE(record0, cursor);
                long length = readU32LE(record0, cursor + 4);
                if (length < 8 || cursor + length > exthEnd) {
                    break;
                }
                if (type == 201 && length >= 12) {
                    coverOffset = readU32LE(record0, cursor + 8);
                } else if (type == 202 && length >= 12) {
                    thumbOffset = readU32LE(record0, cursor + 8);
                }
                cursor += (int) length;
            }
            long imageOffset = coverOffset >= 0 && coverOffset != 0xFFFFFFFFL
                    ? coverOffset
                    : thumbOffset;
            if (imageOffset < 0 || imageOffset == 0xFFFFFFFFL) {
                return null;
            }
            long recordIndex = firstImage + imageOffset;
            if (recordIndex < 0 || recordIndex >= recordCount) {
                return null;
            }
            long start = offsets[(int) recordIndex];
            long end = recordIndex + 1 < recordCount
                    ? offsets[(int) recordIndex + 1]
                    : file.length();
            if (start <= 0 || end <= start || end > file.length()) {
                return null;
            }
            long imageLength = end - start;
            if (imageLength > MAX_ZIP_ENTRY_BYTES) {
                return null;
            }
            byte[] image = new byte[(int) imageLength];
            file.seek(start);
            file.readFully(image);
            return decodeBytes(image, maxSize);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (file != null) {
                try {
                    file.close();
                } catch (IOException ignored) {}
            }
        }
    }

    private static Bitmap fb2Cover(String path, int maxSize) {
        FileInputStream in = null;
        try {
            File file = new File(path);
            long length = file.length();
            if (length <= 0 || length > MAX_ZIP_ENTRY_BYTES) {
                return null;
            }
            in = new FileInputStream(file);
            byte[] data = new byte[(int) length];
            int offset = 0;
            while (offset < data.length) {
                int read = in.read(data, offset, data.length - offset);
                if (read <= 0) {
                    break;
                }
                offset += read;
            }
            // ISO-8859-1 keeps ASCII markup and base64 intact regardless of
            // whether the book text is UTF-8 or Windows-1251.
            String xml = new String(data, 0, offset, StandardCharsets.ISO_8859_1);
            String lower = xml.toLowerCase(Locale.US);
            String coverId = null;
            int coverStart = lower.indexOf("<coverpage");
            if (coverStart >= 0) {
                int coverEnd = lower.indexOf("</coverpage>", coverStart);
                if (coverEnd < 0) {
                    coverEnd = Math.min(xml.length(), coverStart + 8192);
                }
                String cover = xml.substring(coverStart, coverEnd);
                Matcher imageMatcher = IMAGE_TAG.matcher(cover);
                if (imageMatcher.find()) {
                    String href = attrValueLoose(imageMatcher.group(), "href");
                    if (href != null && !href.isEmpty()) {
                        int hash = href.lastIndexOf('#');
                        coverId = hash >= 0 ? href.substring(hash + 1) : href;
                    }
                }
            }
            if (coverId == null || coverId.isEmpty()) {
                return null;
            }
            Matcher binaryMatcher = BINARY_TAG.matcher(xml);
            while (binaryMatcher.find()) {
                String id = attrValue(binaryMatcher.group(), "id");
                if (id == null || !id.equalsIgnoreCase(coverId)) {
                    continue;
                }
                int start = binaryMatcher.end();
                int end = lower.indexOf("</binary>", start);
                if (end <= start || end - start > MAX_ZIP_ENTRY_BYTES) {
                    return null;
                }
                String base64 = xml.substring(start, end);
                byte[] decoded = Base64.decode(base64, Base64.DEFAULT);
                return decodeBytes(decoded, maxSize);
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {}
            }
        }
    }

    // ------------------------------------------------------------- APK icons

    private static Bitmap packageIcon(
            Context context, String inputPath, String outputPath, int maxSize) {
        String lower = inputPath.toLowerCase(Locale.US);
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
                    String name = entry.getName().toLowerCase(Locale.US);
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
