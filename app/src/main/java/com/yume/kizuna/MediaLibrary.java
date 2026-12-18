package com.yume.kizuna;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * MediaStore 中的视频、音频读写。图片继续由 PhotoStore 负责。
 * HTTP 层只关心 kind（video / audio），不直接接触 Android API。
 */
final class MediaLibrary {

    static final String KIND_VIDEO = "video";
    static final String KIND_AUDIO = "audio";
    static final String ALBUM_NAME = "Kizuna";
    static final long MAX_UPLOAD_BYTES = 300L * 1024 * 1024;

    private static final LruCache<String, byte[]> THUMB_CACHE = new LruCache<String, byte[]>(32 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return Math.max(1, value.length / 1024);
        }
    };

    private MediaLibrary() {
    }

    static boolean isKind(String kind) {
        return KIND_VIDEO.equals(kind) || KIND_AUDIO.equals(kind);
    }

    private static Uri collection(String kind) {
        return KIND_VIDEO.equals(kind)
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    }

    private static String noun(String kind) {
        return KIND_VIDEO.equals(kind) ? "视频" : "音频";
    }

    private static long count(Context ctx, String kind) {
        return count(ctx, kind, null, null);
    }

    private static long count(Context ctx, String kind, String selection, String[] selectionArgs) {
        try (Cursor c = ctx.getContentResolver().query(collection(kind),
                new String[]{MediaStore.MediaColumns._ID}, selection, selectionArgs, null)) {
            return c == null ? 0 : c.getCount();
        } catch (Exception e) {
            return 0;
        }
    }

    static long countVideos(Context ctx) {
        return count(ctx, KIND_VIDEO);
    }

    static long countAudios(Context ctx) {
        return count(ctx, KIND_AUDIO);
    }

    static JSONObject list(Context ctx, String kind, int offset, int limit, String sort) throws Exception {
        return list(ctx, kind, offset, limit, sort, 0L, 0L);
    }

    static JSONObject list(Context ctx, String kind, int offset, int limit, String sort,
                           long fromMs, long toMs) throws Exception {
        offset = Math.max(0, offset);
        limit = Math.max(1, Math.min(200, limit));
        String order;
        if ("date_asc".equals(sort)) {
            order = MediaStore.MediaColumns.DATE_ADDED + " ASC";
        } else if ("name".equals(sort)) {
            order = MediaStore.MediaColumns.DISPLAY_NAME + " ASC";
        } else {
            order = MediaStore.MediaColumns.DATE_ADDED + " DESC";
        }

        String[] projection;
        if (KIND_VIDEO.equals(kind)) {
            projection = new String[]{
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.WIDTH,
                    MediaStore.MediaColumns.HEIGHT,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.Video.VideoColumns.BUCKET_DISPLAY_NAME,
                    MediaStore.Video.VideoColumns.DURATION
            };
        } else {
            projection = new String[]{
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.Audio.AudioColumns.TITLE,
                    MediaStore.Audio.AudioColumns.ARTIST,
                    MediaStore.Audio.AudioColumns.ALBUM,
                    MediaStore.Audio.AudioColumns.DURATION
            };
        }

        StringBuilder where = new StringBuilder();
        java.util.ArrayList<String> whereArgs = new java.util.ArrayList<>();
        if (fromMs > 0) {
            where.append(MediaStore.MediaColumns.DATE_ADDED).append(" >= ?");
            whereArgs.add(String.valueOf(fromMs / 1000L));
        }
        if (toMs > 0) {
            if (where.length() > 0) where.append(" AND ");
            where.append(MediaStore.MediaColumns.DATE_ADDED).append(" < ?");
            whereArgs.add(String.valueOf(toMs / 1000L));
        }
        String selection = where.length() == 0 ? null : where.toString();
        String[] selectionArgs = whereArgs.isEmpty() ? null
                : whereArgs.toArray(new String[0]);

        JSONArray items = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(collection(kind), projection, selection, selectionArgs, order)) {
            if (c != null) {
                int skipped = 0;
                while (skipped < offset && c.moveToNext()) {
                    skipped++;
                }
                int taken = 0;
                while (taken < limit && c.moveToNext()) {
                    long id = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID));
                    String name = c.getString(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME));
                    String mime = c.getString(c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE));
                    long size = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE));
                    long dateAdded = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED));
                    long dateModified = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED));
                    int duration = 0;
                    int durationIndex = c.getColumnIndex("duration");
                    if (durationIndex >= 0) {
                        duration = c.getInt(durationIndex);
                    }
                    String title = null;
                    String artist = null;
                    String album = null;
                    String bucket = "";
                    if (KIND_VIDEO.equals(kind)) {
                        int bucketIndex = c.getColumnIndex("bucket_display_name");
                        if (bucketIndex >= 0) bucket = c.getString(bucketIndex);
                        title = name;
                    } else {
                        int titleIndex = c.getColumnIndex("title");
                        if (titleIndex >= 0) title = c.getString(titleIndex);
                        int artistIndex = c.getColumnIndex("artist");
                        if (artistIndex >= 0) artist = c.getString(artistIndex);
                        int albumIndex = c.getColumnIndex("album");
                        if (albumIndex >= 0) album = c.getString(albumIndex);
                    }
                    if (name == null || name.isEmpty()) {
                        name = title != null && !title.isEmpty()
                                ? title : (KIND_VIDEO.equals(kind) ? "video_" : "audio_") + id;
                    }
                    if (title == null || title.isEmpty()) title = name;
                    if (mime == null || mime.isEmpty()) mime = mimeFromName(kind, name);
                    if (bucket == null) bucket = "";

                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("kind", kind);
                    o.put("key", kind + ":" + id);
                    o.put("name", name);
                    o.put("title", title);
                    o.put("artist", artist == null ? "" : artist);
                    o.put("album", album == null ? "" : album);
                    o.put("size", size);
                    o.put("duration", duration);
                    o.put("dateAdded", dateAdded * 1000L);
                    o.put("dateModified", dateModified * 1000L);
                    o.put("mime", mime);
                    o.put("bucket", bucket);
                    if (KIND_VIDEO.equals(kind)) {
                        int widthIndex = c.getColumnIndex("width");
                        int heightIndex = c.getColumnIndex("height");
                        o.put("width", widthIndex >= 0 ? c.getInt(widthIndex) : 0);
                        o.put("height", heightIndex >= 0 ? c.getInt(heightIndex) : 0);
                        o.put("thumbUrl", "/api/media-thumb/video/" + id + "?size=480");
                    } else {
                        o.put("width", 0);
                        o.put("height", 0);
                    }
                    o.put("url", "/api/media/" + kind + "/" + id);
                    o.put("downloadUrl", "/api/media-download/" + kind + "/" + id);
                    items.put(o);
                    taken++;
                }
            }
        }

        JSONObject res = new JSONObject();
        res.put("total", count(ctx, kind, selection, selectionArgs));
        res.put("from", Math.max(0L, fromMs));
        res.put("to", Math.max(0L, toMs));
        res.put("offset", offset);
        res.put("limit", limit);
        res.put("items", items);
        return res;
    }

    static JSONObject meta(Context ctx, String kind, long id) {
        Uri uri = ContentUris.withAppendedId(collection(kind), id);
        String[] projection = {
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.MIME_TYPE
        };
        try (Cursor c = ctx.getContentResolver().query(uri, projection, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                long size = c.getLong(1);
                String mime = c.getString(2);
                if (size <= 0) {
                    size = statSize(ctx, uri);
                }
                if (name == null || name.isEmpty()) {
                    name = (KIND_VIDEO.equals(kind) ? "video_" : "audio_") + id;
                }
                if (mime == null || mime.isEmpty()) mime = mimeFromName(kind, name);
                JSONObject o = new JSONObject();
                o.put("kind", kind);
                o.put("id", id);
                o.put("key", kind + ":" + id);
                o.put("name", name);
                o.put("size", size);
                o.put("mime", mime);
                return o;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static long statSize(Context ctx, Uri uri) {
        ParcelFileDescriptor pfd = null;
        try {
            pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            return pfd == null ? 0 : pfd.getStatSize();
        } catch (Exception e) {
            return 0;
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static byte[] thumbnail(Context ctx, String kind, long id, int size) {
        if (!KIND_VIDEO.equals(kind)) {
            return null;
        }
        size = Math.max(96, Math.min(1024, size));
        String key = kind + ":" + id + ":" + size;
        byte[] cached = THUMB_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        ContentResolver cr = ctx.getContentResolver();
        Uri uri = ContentUris.withAppendedId(collection(kind), id);
        byte[] result = null;

        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Bitmap bmp = cr.loadThumbnail(uri, new Size(size, size), null);
                if (bmp != null) {
                    result = compress(bmp, 82);
                    bmp.recycle();
                }
            } catch (Exception ignored) {
            }
        }

        if (result == null) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(ctx, uri);
                Bitmap frame = retriever.getFrameAtTime(1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame == null) {
                    frame = retriever.getFrameAtTime();
                }
                if (frame != null) {
                    int max = Math.max(frame.getWidth(), frame.getHeight());
                    if (max > size) {
                        float scale = size / (float) max;
                        Bitmap scaled = Bitmap.createScaledBitmap(frame,
                                Math.max(1, Math.round(frame.getWidth() * scale)),
                                Math.max(1, Math.round(frame.getHeight() * scale)), true);
                        if (scaled != frame) {
                            frame.recycle();
                        }
                        frame = scaled;
                    }
                    result = compress(frame, 82);
                    frame.recycle();
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                }
            }
        }

        if (result != null) {
            THUMB_CACHE.put(key, result);
        }
        return result;
    }

    private static byte[] compress(Bitmap bmp, int quality) {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        return bos.toByteArray();
    }

    static long writeRange(Context ctx, String kind, long id, long start, long length, OutputStream out)
            throws IOException {
        Uri uri = ContentUris.withAppendedId(collection(kind), id);
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) {
            throw new IOException("无法读取" + noun(kind));
        }
        try {
            long skipped = 0;
            while (skipped < start) {
                long n = is.skip(start - skipped);
                if (n <= 0) {
                    if (is.read() < 0) {
                        break;
                    }
                    n = 1;
                }
                skipped += n;
            }
            return PhotoStore.copyN(is, out, length);
        } finally {
            try {
                is.close();
            } catch (Exception ignored) {
            }
        }
    }

    static JSONObject saveUpload(Context ctx, String kind, String rawName, String mime,
                                 InputStream body, long length) throws IOException {
        if (!isKind(kind)) {
            throw new IOException("不支持的媒体类型");
        }
        String name = sanitizeName(rawName, kind, mime);
        mime = resolveMime(kind, name, mime);
        if (length <= 0) {
            throw new IOException("文件内容为空");
        }
        if (length > MAX_UPLOAD_BYTES) {
            throw new IOException("文件过大，单个文件最大 300MB");
        }

        ContentResolver cr = ctx.getContentResolver();
        Uri target = collection(kind);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (KIND_VIDEO.equals(kind) ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC)
                            + "/" + ALBUM_NAME);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);

            Uri uri = cr.insert(target, values);
            if (uri == null) {
                throw new IOException("无法写入手机媒体库");
            }
            long id = ContentUris.parseId(uri);
            long written;
            try (OutputStream os = cr.openOutputStream(uri, "w")) {
                if (os == null) {
                    throw new IOException("无法打开媒体库输出流");
                }
                written = PhotoStore.copyN(body, os, length);
                os.flush();
            } catch (Exception e) {
                try {
                    cr.delete(uri, null, null);
                } catch (Exception ignored) {
                }
                throw e instanceof IOException ? (IOException) e
                        : new IOException("写入失败：" + e.getMessage());
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);

            JSONObject o = new JSONObject();
            put(o, "id", id);
            put(o, "kind", kind);
            put(o, "key", kind + ":" + id);
            put(o, "name", name);
            put(o, "size", written);
            put(o, "mime", mime);
            return o;
        }

        File dir = new File(Environment.getExternalStoragePublicDirectory(
                KIND_VIDEO.equals(kind) ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC),
                ALBUM_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建媒体目录，请检查存储权限");
        }
        File file = uniqueFile(dir, name);
        long written;
        try (FileOutputStream fos = new FileOutputStream(file)) {
            written = PhotoStore.copyN(body, fos, length);
            fos.flush();
        }
        MediaScannerConnection.scanFile(ctx, new String[]{file.getAbsolutePath()}, new String[]{mime}, null);

        JSONObject o = new JSONObject();
        put(o, "id", 0);
        put(o, "kind", kind);
        put(o, "key", kind + ":0");
        put(o, "name", file.getName());
        put(o, "size", written);
        put(o, "mime", mime);
        return o;
    }

    private static String resolveMime(String kind, String name, String mime) throws IOException {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT).trim();
        if (m.equals("application/octet-stream") || !m.contains("/")) m = "";
        String byName = mimeFromName(kind, name);
        if (m.isEmpty()) m = byName;
        if (!m.startsWith(kind + "/")) {
            if (byName.startsWith(kind + "/")) {
                m = byName;
            } else {
                throw new IOException("请选择" + noun(kind) + "文件"
                        + (KIND_VIDEO.equals(kind) ? "（mp4 / webm / mov / mkv 等）"
                        : "（mp3 / m4a / wav / flac / ogg 等）"));
            }
        }
        return m;
    }

    static JSONObject delete(Context ctx, String kind, long id) {
        JSONObject r = new JSONObject();
        try {
            int n = ctx.getContentResolver().delete(ContentUris.withAppendedId(collection(kind), id),
                    null, null);
            put(r, "ok", n > 0);
            put(r, "id", id);
            put(r, "kind", kind);
            if (n == 0) {
                put(r, "message", noun(kind) + "不存在或已被删除");
            }
        } catch (Exception e) {
            String cls = e.getClass().getSimpleName();
            boolean needConfirm = cls.contains("RecoverableSecurity") || e instanceof SecurityException;
            put(r, "ok", false);
            put(r, "id", id);
            put(r, "kind", kind);
            put(r, "needConfirm", needConfirm);
            String msg;
            if (needConfirm) {
                if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                    msg = "无法删除其他应用的" + noun(kind)
                            + "：请在手机上打开 Kizuna，点击「去开启」授予「所有文件访问权限」后再试";
                } else {
                    msg = "这个" + noun(kind)
                            + "由其他应用创建，Android 11 及以上需要在手机上确认后才能删除";
                }
            } else {
                msg = "删除失败：" + (e.getMessage() == null ? cls : e.getMessage());
            }
            put(r, "message", msg);
        }
        return r;
    }

    static void writeZip(Context ctx, String kind, List<Long> ids, OutputStream out) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        Uri collection = collection(kind);
        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(out, 64 * 1024));
        Set<String> used = new HashSet<String>();
        for (long id : ids) {
            Uri uri = ContentUris.withAppendedId(collection, id);
            String name = null;
            try (Cursor c = cr.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                }
            } catch (Exception ignored) {
            }
            if (name == null || name.isEmpty()) {
                continue;
            }
            name = name.replace('/', '_').replace('\\', '_');
            String entry = name;
            if (!used.add(entry)) {
                entry = id + "_" + name;
                used.add(entry);
            }
            InputStream is = null;
            try {
                is = cr.openInputStream(uri);
                if (is == null) {
                    continue;
                }
                zos.putNextEntry(new ZipEntry(entry));
                PhotoStore.copyN(is, zos, -1);
                zos.closeEntry();
            } catch (Exception ignored) {
            } finally {
                if (is != null) {
                    try {
                        is.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        zos.finish();
        zos.flush();
    }

    static String mimeFromName(String kind, String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (KIND_VIDEO.equals(kind)) {
            if (n.endsWith(".mp4")) return "video/mp4";
            if (n.endsWith(".m4v")) return "video/x-m4v";
            if (n.endsWith(".webm")) return "video/webm";
            if (n.endsWith(".mov")) return "video/quicktime";
            if (n.endsWith(".mkv")) return "video/x-matroska";
            if (n.endsWith(".3gp") || n.endsWith(".3g2")) return "video/3gpp";
            if (n.endsWith(".avi")) return "video/x-msvideo";
            if (n.endsWith(".ts")) return "video/mp2t";
            if (n.endsWith(".m2ts")) return "video/mp2t";
            if (n.endsWith(".flv")) return "video/x-flv";
            if (n.endsWith(".wmv")) return "video/x-ms-wmv";
            return "video/mp4";
        }
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".aac")) return "audio/aac";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".flac")) return "audio/flac";
        if (n.endsWith(".ogg") || n.endsWith(".oga")) return "audio/ogg";
        if (n.endsWith(".opus")) return "audio/opus";
        if (n.endsWith(".wma")) return "audio/x-ms-wma";
        if (n.endsWith(".amr")) return "audio/amr";
        if (n.endsWith(".ape")) return "audio/x-ape";
        return "audio/mpeg";
    }

    private static String extensionForMime(String mime, String kind) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (KIND_VIDEO.equals(kind)) {
            if (m.contains("webm")) return ".webm";
            if (m.contains("quicktime")) return ".mov";
            if (m.contains("matroska")) return ".mkv";
            if (m.contains("x-m4v")) return ".m4v";
            if (m.contains("3gpp")) return ".3gp";
            if (m.contains("x-msvideo")) return ".avi";
            if (m.contains("mp2t")) return ".ts";
            if (m.contains("x-flv")) return ".flv";
            if (m.contains("wmv")) return ".wmv";
            return ".mp4";
        }
        if (m.contains("mp4")) return ".m4a";
        if (m.contains("aac")) return ".aac";
        if (m.contains("wav")) return ".wav";
        if (m.contains("flac")) return ".flac";
        if (m.contains("ogg")) return ".ogg";
        if (m.contains("opus")) return ".opus";
        if (m.contains("x-ms-wma")) return ".wma";
        if (m.contains("amr")) return ".amr";
        if (m.contains("ape")) return ".ape";
        return ".mp3";
    }

    private static String sanitizeName(String rawName, String kind, String mime) {
        String name = rawName == null ? "" : rawName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 120; i++) {
            char ch = name.charAt(i);
            if (ch < 32 || ch == 127 || "<>:\"|?*".indexOf(ch) >= 0) {
                sb.append('_');
            } else {
                sb.append(ch);
            }
        }
        name = sb.toString().trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = (KIND_VIDEO.equals(kind) ? "video_" : "audio_")
                    + System.currentTimeMillis() + extensionForMime(mime, kind);
        }
        if (name.lastIndexOf('.') <= 0) {
            name = name + extensionForMime(mime, kind);
        }
        return name;
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) {
            return f;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            f = new File(dir, base + "_" + i + ext);
            if (!f.exists()) {
                return f;
            }
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception ignored) {
        }
    }
}
