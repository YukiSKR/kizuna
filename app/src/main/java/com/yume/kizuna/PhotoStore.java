package com.yume.kizuna;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
 * 所有对手机相册（MediaStore）的读写操作都集中在这里。
 * 这样 HTTP 层（PhotoServer）只负责协议，不直接接触 Android API。
 */
final class PhotoStore {

    private static final Uri COLLECTION = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    static final String ALBUM_NAME = "Kizuna";
    static final long MAX_UPLOAD_BYTES = 300L * 1024 * 1024;

    /** 缩略图内存缓存，约 48MB，避免网页滚动时反复解码 */
    private static final LruCache<String, byte[]> THUMB_CACHE = new LruCache<String, byte[]>(48 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return Math.max(1, value.length / 1024);
        }
    };

    private PhotoStore() {
    }

    // ------------------------------------------------------------------ 查询

    static long countPhotos(Context ctx) {
        return countPhotos(ctx, null, null);
    }

    private static long countPhotos(Context ctx, String selection, String[] selectionArgs) {
        try (Cursor c = ctx.getContentResolver().query(
                COLLECTION, new String[]{MediaStore.Images.Media._ID}, selection, selectionArgs, null)) {
            return c == null ? 0 : c.getCount();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 分页查询相册图片。sort: date_desc（默认）| date_asc | name
     */
    static JSONObject listPhotos(Context ctx, int offset, int limit, String sort) throws Exception {
        return listPhotos(ctx, offset, limit, sort, 0L, 0L);
    }

    static JSONObject listPhotos(Context ctx, int offset, int limit, String sort,
                                 long fromMs, long toMs) throws Exception {
        offset = Math.max(0, offset);
        limit = Math.max(1, Math.min(200, limit));

        String order;
        if ("date_asc".equals(sort)) {
            order = MediaStore.Images.Media.DATE_ADDED + " ASC";
        } else if ("name".equals(sort)) {
            order = MediaStore.Images.Media.DISPLAY_NAME + " ASC";
        } else {
            order = MediaStore.Images.Media.DATE_ADDED + " DESC";
        }
        // 注意：Android 11+ 的 MediaProvider 不允许 sortOrder 里带 LIMIT/OFFSET
        // （会抛 IllegalArgumentException: Invalid token LIMIT），
        // 所以查询只按字段排序，分页在游标里自己跳过 offset 行、取 limit 行。

        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        };

        StringBuilder where = new StringBuilder();
        java.util.ArrayList<String> whereArgs = new java.util.ArrayList<>();
        if (fromMs > 0) {
            where.append(MediaStore.Images.Media.DATE_ADDED).append(" >= ?");
            whereArgs.add(String.valueOf(fromMs / 1000L));
        }
        if (toMs > 0) {
            if (where.length() > 0) where.append(" AND ");
            where.append(MediaStore.Images.Media.DATE_ADDED).append(" < ?");
            whereArgs.add(String.valueOf(toMs / 1000L));
        }
        String selection = where.length() == 0 ? null : where.toString();
        String[] selectionArgs = whereArgs.isEmpty() ? null
                : whereArgs.toArray(new String[0]);

        JSONArray items = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(COLLECTION, projection, selection, selectionArgs, order)) {
            if (c != null) {
                int skipped = 0;
                while (skipped < offset && c.moveToNext()) {
                    skipped++;
                }
                int taken = 0;
                while (taken < limit && c.moveToNext()) {
                    long id = c.getLong(0);
                    String name = c.getString(1);
                    String mime = c.getString(7);
                    String bucket = c.getString(8);

                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("name", name == null ? ("IMG_" + id + ".jpg") : name);
                    o.put("size", c.getLong(2));
                    o.put("dateAdded", c.getLong(3) * 1000L);
                    o.put("dateModified", c.getLong(4) * 1000L);
                    o.put("width", c.getInt(5));
                    o.put("height", c.getInt(6));
                    o.put("mime", mime == null ? "image/jpeg" : mime);
                    o.put("bucket", bucket == null ? "" : bucket);
                    o.put("thumbUrl", "/api/thumb/" + id + "?size=400");
                    o.put("url", "/api/photo/" + id);
                    o.put("downloadUrl", "/api/download/" + id);
                    items.put(o);
                    taken++;
                }
            }
        }

        JSONObject res = new JSONObject();
        res.put("total", countPhotos(ctx, selection, selectionArgs));
        res.put("from", Math.max(0L, fromMs));
        res.put("to", Math.max(0L, toMs));
        res.put("offset", offset);
        res.put("limit", limit);
        res.put("items", items);
        return res;
    }

    /** 查询单张照片的元信息：name / size / mime，不存在返回 null */
    static JSONObject meta(Context ctx, long id) {
        Uri uri = ContentUris.withAppendedId(COLLECTION, id);
        try (Cursor c = ctx.getContentResolver().query(uri,
                new String[]{
                        MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.SIZE,
                        MediaStore.Images.Media.MIME_TYPE
                }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                JSONObject o = new JSONObject();
                String name = c.getString(0);
                long size = c.getLong(1);
                String mime = c.getString(2);
                if (size <= 0) {
                    size = statSize(ctx, uri);
                }
                o.put("name", name == null ? ("IMG_" + id) : name);
                o.put("size", size);
                o.put("mime", mime == null ? "application/octet-stream" : mime);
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

    // ------------------------------------------------------------------ 缩略图

    static byte[] thumbnail(Context ctx, long id, int size) {
        size = Math.max(96, Math.min(1024, size));
        String key = id + ":" + size;
        byte[] cached = THUMB_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        ContentResolver cr = ctx.getContentResolver();
        Uri uri = ContentUris.withAppendedId(COLLECTION, id);
        byte[] result = null;

        // Android 10+ 直接走系统缩略图接口，速度快且省内存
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

        // 兜底：自己按 inSampleSize 解码再缩放
        if (result == null) {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                try (InputStream is = cr.openInputStream(uri)) {
                    BitmapFactory.decodeStream(is, null, opts);
                }
                int sample = 1;
                while (opts.outWidth / (sample * 2) >= size && opts.outHeight / (sample * 2) >= size) {
                    sample *= 2;
                }
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                Bitmap bmp;
                try (InputStream is = cr.openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(is, null, opts);
                }
                if (bmp != null) {
                    int max = Math.max(bmp.getWidth(), bmp.getHeight());
                    if (max > size) {
                        float scale = size / (float) max;
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                                Math.max(1, Math.round(bmp.getWidth() * scale)),
                                Math.max(1, Math.round(bmp.getHeight() * scale)), true);
                        if (scaled != bmp) {
                            bmp.recycle();
                        }
                        bmp = scaled;
                    }
                    result = compress(bmp, 82);
                    bmp.recycle();
                }
            } catch (Exception ignored) {
            }
        }

        if (result != null) {
            THUMB_CACHE.put(key, result);
        }
        return result;
    }

    private static byte[] compress(Bitmap bmp, int quality) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------ 原图读取

    /** 从 start 开始向 out 写出 length 字节（length < 0 表示写到末尾），返回实际写出字节数 */
    static long writeRange(Context ctx, long id, long start, long length, OutputStream out) throws IOException {
        Uri uri = ContentUris.withAppendedId(COLLECTION, id);
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) {
            throw new IOException("无法读取照片");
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
            return copyN(is, out, length);
        } finally {
            try {
                is.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 上传（电脑 -> 手机）

    static JSONObject saveUpload(Context ctx, String rawName, String mime, InputStream body, long length)
            throws IOException {
        String name = sanitizeName(rawName);
        if (mime == null || !mime.toLowerCase(Locale.ROOT).startsWith("image/")) {
            mime = mimeFromName(name);
        }
        if (!mime.startsWith("image/")) {
            throw new IOException("仅支持上传图片文件（jpg / png / webp / gif / heic 等）");
        }
        if (length <= 0) {
            throw new IOException("文件内容为空");
        }
        if (length > MAX_UPLOAD_BYTES) {
            throw new IOException("文件过大，单张图片最大 300MB");
        }

        ContentResolver cr = ctx.getContentResolver();

        if (Build.VERSION.SDK_INT >= 29) {
            // Android 10+ 通过 MediaStore 写入，不需要存储权限
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, mime);
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + ALBUM_NAME);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            Uri uri = cr.insert(COLLECTION, values);
            if (uri == null) {
                throw new IOException("无法写入手机相册");
            }
            long id = ContentUris.parseId(uri);
            long written;
            try (OutputStream os = cr.openOutputStream(uri, "w")) {
                if (os == null) {
                    throw new IOException("无法打开相册输出流");
                }
                written = copyN(body, os, length);
                os.flush();
            } catch (Exception e) {
                try {
                    cr.delete(uri, null, null);
                } catch (Exception ignored) {
                }
                throw e instanceof IOException ? (IOException) e : new IOException("写入失败：" + e.getMessage());
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);

            JSONObject o = new JSONObject();
            put(o, "id", id);
            put(o, "name", name);
            put(o, "size", written);
            put(o, "mime", mime);
            return o;
        }

        // Android 9 及以下：写入公共 Pictures 目录并通知媒体库扫描
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建相册目录，请检查存储权限");
        }
        File file = uniqueFile(dir, name);
        long written;
        try (FileOutputStream fos = new FileOutputStream(file)) {
            written = copyN(body, fos, length);
            fos.flush();
        }
        MediaScannerConnection.scanFile(ctx, new String[]{file.getAbsolutePath()}, new String[]{mime}, null);

        JSONObject o = new JSONObject();
        put(o, "id", 0);
        put(o, "name", file.getName());
        put(o, "size", written);
        put(o, "mime", mime);
        return o;
    }

    // ------------------------------------------------------------------ 删除

    static JSONObject delete(Context ctx, long id) {
        JSONObject r = new JSONObject();
        try {
            int n = ctx.getContentResolver().delete(ContentUris.withAppendedId(COLLECTION, id), null, null);
            put(r, "ok", n > 0);
            put(r, "id", id);
            if (n == 0) {
                put(r, "message", "照片不存在或已被删除");
            }
        } catch (Exception e) {
            String cls = e.getClass().getSimpleName();
            boolean needConfirm = cls.contains("RecoverableSecurity") || e instanceof SecurityException;
            put(r, "ok", false);
            put(r, "id", id);
            put(r, "needConfirm", needConfirm);
            String msg;
            if (needConfirm) {
                if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                    msg = "无法删除其他应用的照片：请在手机上打开 Kizuna，点击「去开启」授予「所有文件访问权限」后再试";
                } else {
                    msg = "这张照片由其他应用创建，Android 11 及以上需要在手机上确认后才能删除";
                }
            } else {
                msg = "删除失败：" + (e.getMessage() == null ? cls : e.getMessage());
            }
            put(r, "message", msg);
        }
        return r;
    }

    /** org.json 的 put 会抛受检异常，这里统一吞掉（只用于内部构造结果对象） */
    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ 打包下载

    static void writeZip(Context ctx, List<Long> ids, OutputStream out) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(out, 64 * 1024));
        Set<String> used = new HashSet<String>();
        for (long id : ids) {
            Uri uri = ContentUris.withAppendedId(COLLECTION, id);
            String name = null;
            try (Cursor c = cr.query(uri, new String[]{MediaStore.Images.Media.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                }
            } catch (Exception ignored) {
            }
            if (name == null || name.isEmpty()) {
                continue;
            }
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
                copyN(is, zos, -1);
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

    // ------------------------------------------------------------------ 工具方法

    static String mimeFromName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".heic") || n.endsWith(".heif")) return "image/heic";
        if (n.endsWith(".avif")) return "image/avif";
        return "application/octet-stream";
    }

    static String extensionForMime(String mime) {
        if (mime == null) return ".jpg";
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("png")) return ".png";
        if (m.contains("webp")) return ".webp";
        if (m.contains("gif")) return ".gif";
        if (m.contains("bmp")) return ".bmp";
        if (m.contains("heic") || m.contains("heif")) return ".heic";
        if (m.contains("avif")) return ".avif";
        return ".jpg";
    }

    private static String sanitizeName(String raw) {
        String name = raw == null ? "" : raw;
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
            name = "photo_" + System.currentTimeMillis() + ".jpg";
        }
        if (name.lastIndexOf('.') <= 0) {
            name = name + ".jpg";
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

    /** 精确复制：length >= 0 时最多复制 length 字节，否则复制到流末尾 */
    static long copyN(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        while (length < 0 || total < length) {
            int want = length < 0 ? buf.length : (int) Math.min(buf.length, length - total);
            int n = in.read(buf, 0, want);
            if (n < 0) {
                break;
            }
            out.write(buf, 0, n);
            total += n;
        }
        return total;
    }

    /** 简单包装，便于从内存字节构造输入流 */
    static InputStream bytesStream(byte[] data) {
        return new ByteArrayInputStream(data);
    }
}
