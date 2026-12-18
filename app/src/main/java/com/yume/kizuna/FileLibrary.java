package com.yume.kizuna;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.util.LruCache;
import android.webkit.MimeTypeMap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Direct shared-storage browsing, file operations and a global file index. */
final class FileLibrary {
    static final long MAX_UPLOAD_BYTES = 300L * 1024 * 1024;
    static final String DEFAULT_UPLOAD_ROOT = "/sdcard/download/Kizuna";
    private static final int MAX_INDEX_ENTRIES = 40000;
    private static final long MAX_INDEX_MS = 5000;
    private static final long INDEX_TTL_MS = 30000;

    private static final Object INDEX_LOCK = new Object();
    private static List<File> cachedIndex;
    private static long cachedIndexAt;
    private static boolean cachedIndexPartial;

    private static final LruCache<String, byte[]> THUMB_CACHE =
            new LruCache<String, byte[]>(32 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, byte[] value) {
                    return value.length;
                }
            };

    private FileLibrary() {
    }

    static boolean isAllFilesAccess(Context ctx) {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    static List<File> roots(Context ctx) {
        List<File> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addRoot(result, seen, Environment.getExternalStorageDirectory());
        File[] external = ctx.getExternalFilesDirs(null);
        if (external != null) {
            for (File dir : external) {
                if (dir == null) {
                    continue;
                }
                String path = dir.getAbsolutePath();
                int cut = path.indexOf("/Android/data");
                if (cut > 0) {
                    path = path.substring(0, cut);
                }
                addRoot(result, seen, new File(path));
            }
        }
        return result;
    }

    private static void addRoot(List<File> result, Set<String> seen, File dir) {
        if (dir == null) {
            return;
        }
        try {
            String canonical = dir.getCanonicalPath();
            if (seen.add(canonical)) {
                result.add(dir);
            }
        } catch (IOException ignored) {
        }
    }

    private static String rootLabel(Context ctx, File root) {
        List<File> all = roots(ctx);
        String primary = canonical(Environment.getExternalStorageDirectory());
        String target = canonical(root);
        if (target.equals(primary)) {
            return "手机存储";
        }
        int removableIndex = 0;
        for (File item : all) {
            String c = canonical(item);
            if (!c.equals(primary)) {
                removableIndex++;
            }
            if (c.equals(target) && removableIndex > 1) {
                return "存储卡 " + removableIndex;
            }
        }
        return "存储卡";
    }

    private static String canonical(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    static JSONObject rootsJson(Context ctx) throws Exception {
        JSONArray items = new JSONArray();
        String primary = canonical(Environment.getExternalStorageDirectory());
        for (File root : roots(ctx)) {
            JSONObject item = new JSONObject();
            item.put("name", rootLabel(ctx, root));
            item.put("path", root.getAbsolutePath());
            item.put("internal", canonical(root).equals(primary));
            item.put("available", root.isDirectory() && root.canRead());
            item.put("writable", root.canWrite());
            try {
                StatFs stat = new StatFs(root.getAbsolutePath());
                long totalBytes = stat.getTotalBytes();
                long freeBytes = stat.getAvailableBytes();
                item.put("totalBytes", totalBytes);
                item.put("freeBytes", freeBytes);
                item.put("usedBytes", Math.max(0, totalBytes - freeBytes));
            } catch (Exception ignored) {
                item.put("totalBytes", 0);
                item.put("freeBytes", 0);
                item.put("usedBytes", 0);
            }
            items.put(item);
        }
        JSONObject result = new JSONObject();
        result.put("roots", items);
        result.put("allFiles", isAllFilesAccess(ctx));
        return result;
    }

    static File resolve(Context ctx, String rawPath) throws IOException {
        String path = rawPath == null ? "" : rawPath.trim();
        if (path.isEmpty()) {
            path = Environment.getExternalStorageDirectory().getAbsolutePath();
        }
        if (path.indexOf('\0') >= 0) {
            throw new IOException("路径无效");
        }
        File file = new File(path);
        if (!file.isAbsolute()) {
            throw new IOException("必须使用绝对路径");
        }
        String canonical = file.getCanonicalPath();
        for (File root : roots(ctx)) {
            String rootCanonical = root.getCanonicalPath();
            if (canonical.equals(rootCanonical)
                    || canonical.startsWith(rootCanonical + File.separator)) {
                return new File(canonical);
            }
        }
        throw new IOException("只能访问手机存储中的文件");
    }

    private static boolean isRoot(Context ctx, File file) {
        String target = canonical(file);
        for (File root : roots(ctx)) {
            if (target.equals(canonical(root))) {
                return true;
            }
        }
        return false;
    }

    static JSONArray crumbs(Context ctx, File dir) throws Exception {
        JSONArray result = new JSONArray();
        String target = dir.getCanonicalPath();
        File matched = null;
        for (File root : roots(ctx)) {
            String rootCanonical = root.getCanonicalPath();
            if (target.equals(rootCanonical)
                    || target.startsWith(rootCanonical + File.separator)) {
                if (matched == null
                        || rootCanonical.length() > matched.getCanonicalPath().length()) {
                    matched = root;
                }
            }
        }
        if (matched == null) {
            JSONObject only = new JSONObject();
            only.put("name", dir.getName());
            only.put("path", dir.getAbsolutePath());
            result.put(only);
            return result;
        }
        String rootCanonical = matched.getCanonicalPath();
        JSONObject rootCrumb = new JSONObject();
        rootCrumb.put("name", rootLabel(ctx, matched));
        rootCrumb.put("path", matched.getAbsolutePath());
        result.put(rootCrumb);
        String relative = target.substring(rootCanonical.length());
        while (relative.startsWith(File.separator)) {
            relative = relative.substring(File.separator.length());
        }
        File current = new File(rootCanonical);
        if (!relative.isEmpty()) {
            for (String part : relative.split(File.separator)) {
                if (part.isEmpty()) {
                    continue;
                }
                current = new File(current, part);
                JSONObject crumb = new JSONObject();
                crumb.put("name", part);
                crumb.put("path", current.getAbsolutePath());
                result.put(crumb);
            }
        }
        return result;
    }

    static JSONObject list(Context ctx, String rawPath, int offset, int limit,
                           String sort, boolean showHidden) throws Exception {
        File dir = resolve(ctx, rawPath);
        if (!dir.exists()) {
            throw new IOException("文件夹不存在");
        }
        if (!dir.isDirectory()) {
            throw new IOException("这不是文件夹");
        }
        if (!dir.canRead()) {
            throw new IOException("无法读取此文件夹，请先在手机上开启「所有文件访问权限」");
        }
        File[] children = dir.listFiles();
        if (children == null) {
            throw new IOException("无法读取此文件夹，请先在手机上开启「所有文件访问权限」");
        }
        List<File> items = new ArrayList<>();
        for (File child : children) {
            if (!showHidden && child.getName().startsWith(".")) {
                continue;
            }
            items.add(child);
        }
        final String sortValue = sort == null ? "date_desc" : sort;
        Collections.sort(items, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                if ("name".equals(sortValue)) {
                    return compareNames(a, b);
                }
                if ("date_asc".equals(sortValue)) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 1000));
        int end = Math.min(items.size(), safeOffset + safeLimit);
        JSONArray array = new JSONArray();
        for (int i = Math.min(safeOffset, items.size()); i < end; i++) {
            array.put(entry(ctx, items.get(i)));
        }
        File parent = isRoot(ctx, dir) ? null : dir.getParentFile();
        JSONObject result = new JSONObject();
        result.put("path", dir.getAbsolutePath());
        result.put("parent", parent == null ? JSONObject.NULL : parent.getAbsolutePath());
        result.put("crumbs", crumbs(ctx, dir));
        result.put("total", items.size());
        result.put("offset", safeOffset);
        result.put("limit", safeLimit);
        result.put("items", array);
        result.put("allFiles", isAllFilesAccess(ctx));
        result.put("canWrite", dir.canWrite());
        return result;
    }

    private static int compareNames(File a, File b) {
        int value = a.getName().toLowerCase(Locale.ROOT)
                .compareTo(b.getName().toLowerCase(Locale.ROOT));
        if (value != 0) {
            return value;
        }
        return a.getAbsolutePath().compareTo(b.getAbsolutePath());
    }

    static JSONObject entry(Context ctx, File file) throws Exception {
        boolean directory = file.isDirectory();
        String kind = kindOf(file);
        String path = file.getAbsolutePath();
        JSONObject item = new JSONObject();
        item.put("id", path);
        item.put("key", "file:" + path);
        item.put("kind", kind);
        item.put("name", file.getName());
        item.put("path", path);
        item.put("isDir", directory);
        item.put("size", directory ? 0 : file.length());
        long modified = file.lastModified();
        item.put("dateAdded", modified);
        item.put("dateModified", modified);
        item.put("title", file.getName());
        item.put("artist", "");
        item.put("album", "");
        item.put("duration", 0);
        item.put("mime", directory ? "" : mimeOf(file.getName()));
        File parent = file.getParentFile();
        item.put("bucket", parent == null ? "" : parent.getName());
        if (directory) {
            File[] children = file.listFiles();
            item.put("childCount", children == null ? 0 : children.length);
        } else {
            String encoded = URLEncoder.encode(path, "UTF-8");
            item.put("url", "/api/file?path=" + encoded);
            item.put("downloadUrl", "/api/file-download?path=" + encoded);
            if ("image".equals(kind)) {
                item.put("thumbUrl", "/api/file-thumb?path=" + encoded + "&size=400");
            }
        }
        return item;
    }

    static String kindOf(File file) {
        if (file.isDirectory()) {
            return "folder";
        }
        String ext = extension(file.getName());
        switch (ext) {
            case "jpg":
            case "jpeg":
            case "png":
            case "webp":
            case "gif":
            case "bmp":
            case "heic":
            case "heif":
            case "avif":
                return "image";
            case "mp4":
            case "m4v":
            case "webm":
            case "mov":
            case "mkv":
            case "3gp":
            case "3g2":
            case "avi":
            case "ts":
            case "m2ts":
            case "flv":
            case "wmv":
                return "video";
            case "mp3":
            case "m4a":
            case "aac":
            case "wav":
            case "flac":
            case "ogg":
            case "oga":
            case "opus":
            case "wma":
            case "amr":
            case "ape":
                return "audio";
            default:
                return "file";
        }
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static String mimeOf(String name) {
        String ext = extension(name);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (mime != null) {
            return mime;
        }
        switch (ext) {
            case "mkv":
                return "video/x-matroska";
            case "ts":
            case "m2ts":
                return "video/mp2t";
            case "flac":
                return "audio/flac";
            case "m4a":
                return "audio/mp4";
            case "opus":
                return "audio/opus";
            case "ape":
                return "audio/ape";
            case "md":
                return "text/markdown";
            default:
                return "application/octet-stream";
        }
    }

    static JSONObject saveUpload(Context ctx, String rawDir, String rawName,
                                 InputStream body, long length) throws Exception {
        if (length <= 0) {
            throw new IOException("文件内容为空");
        }
        if (length > MAX_UPLOAD_BYTES) {
            throw new IOException("文件不能超过 300 MB");
        }
        File dir = resolve(ctx, rawDir);
        if (!dir.isDirectory()) {
            throw new IOException("目标文件夹不存在");
        }
        if (!dir.canWrite()) {
            throw new IOException("当前文件夹不可写，请先在手机上开启「所有文件访问权限」");
        }
        String name = sanitizeName(rawName);
        if (name.isEmpty()) {
            name = "uploaded_file";
        }
        String finalName = uniqueName(dir, name);
        File target = new File(dir, finalName);
        File temp = new File(dir, ".Kizuna_" + System.nanoTime() + ".part");
        boolean completed = false;
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                copyExactly(body, out, length);
            } finally {
                out.close();
            }
            if (!temp.renameTo(target)) {
                throw new IOException("保存文件失败，请确认存储空间和文件权限");
            }
            completed = true;
        } finally {
            if (!completed) {
                temp.delete();
            }
        }
        scanFile(ctx, target);
        invalidateIndex();
        JSONObject result = entry(ctx, target);
        result.put("ok", true);
        return result;
    }

    /** 上传到默认目录 /sdcard/download/Kizuna，并按文件类型自动归类。 */
    static JSONObject saveUploadAuto(Context ctx, String rawName,
                                     InputStream body, long length) throws Exception {
        String category = uploadCategory(rawName);
        File root = new File(Environment.getExternalStorageDirectory(), "download/Kizuna");
        File dir = new File(root, category);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建默认上传目录，请确认已开启「所有文件访问权限」");
        }
        JSONObject result = saveUpload(ctx, dir.getAbsolutePath(), rawName, body, length);
        result.put("category", category);
        result.put("uploadRoot", DEFAULT_UPLOAD_ROOT);
        return result;
    }

    static String uploadCategory(String rawName) {
        String ext = extension(sanitizeName(rawName));
        if (ext.matches("jpg|jpeg|png|webp|gif|bmp|heic|heif|avif|svg|tif|tiff")) {
            return "图片";
        }
        if (ext.matches("mp4|m4v|webm|mov|mkv|3gp|3g2|avi|ts|m2ts|flv|wmv")) {
            return "视频";
        }
        if (ext.matches("mp3|m4a|aac|wav|flac|ogg|oga|opus|wma|amr|ape")) {
            return "音频";
        }
        if (ext.matches("zip|rar|7z|tar|gz|bz2|xz|iso")) {
            return "压缩包";
        }
        if (ext.matches("apk|apks|xapk|aab|exe|msi|dmg|deb|rpm")) {
            return "安装包";
        }
        if (ext.matches("pdf|doc|docx|xls|xlsx|ppt|pptx|txt|md|rtf|csv|odt|ods|odp|epub|mobi|json|xml|html|htm|css|js|java|kt|py|c|cpp|h")) {
            return "文档";
        }
        return "其他";
    }

    private static void copyExactly(InputStream in, OutputStream out, long length)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long remaining = length;
        while (remaining > 0) {
            int want = (int) Math.min(buffer.length, remaining);
            int read = in.read(buffer, 0, want);
            if (read < 0) {
                throw new IOException("上传中断，文件不完整");
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
    }

    static JSONObject mkdir(Context ctx, String rawParent, String rawName) throws Exception {
        File parent = resolve(ctx, rawParent);
        if (!parent.isDirectory()) {
            throw new IOException("目标不是文件夹");
        }
        String name = sanitizeName(rawName);
        if (name.isEmpty()) {
            throw new IOException("文件夹名称不能为空");
        }
        File target = new File(parent, name);
        if (target.exists()) {
            throw new IOException("同名文件或文件夹已存在");
        }
        if (!parent.canWrite()) {
            throw new IOException("当前文件夹不可写，请先在手机上开启「所有文件访问权限」");
        }
        if (!target.mkdir()) {
            throw new IOException("新建文件夹失败，请确认权限或名称是否有效");
        }
        invalidateIndex();
        return entry(ctx, target);
    }

    static JSONObject rename(Context ctx, String rawPath, String rawName) throws Exception {
        File source = resolve(ctx, rawPath);
        if (!source.exists()) {
            throw new IOException("文件或文件夹不存在");
        }
        if (isRoot(ctx, source)) {
            throw new IOException("不能重命名存储根目录");
        }
        String name = sanitizeName(rawName);
        if (name.isEmpty()) {
            throw new IOException("名称不能为空");
        }
        File parent = source.getParentFile();
        if (parent == null) {
            throw new IOException("无法重命名此项目");
        }
        File target = new File(parent, name);
        if (source.getName().equals(name)) {
            return entry(ctx, source);
        }
        if (target.exists()) {
            throw new IOException("目标名称已存在");
        }
        if (!parent.canWrite()) {
            throw new IOException("当前文件夹不可写，请先在手机上开启「所有文件访问权限」");
        }
        String oldPath = source.getAbsolutePath();
        if (!source.renameTo(target)) {
            throw new IOException("重命名失败，请确认权限或存储状态");
        }
        forgetMedia(ctx, oldPath);
        if (!target.isDirectory()) {
            scanFile(ctx, target);
        }
        invalidateIndex();
        return entry(ctx, target);
    }

    static JSONObject deleteMany(Context ctx, JSONArray paths) throws Exception {
        int deleted = 0;
        int failed = 0;
        JSONArray results = new JSONArray();
        if (paths != null) {
            for (int i = 0; i < paths.length(); i++) {
                String rawPath = paths.optString(i, "");
                JSONObject itemResult = new JSONObject();
                itemResult.put("path", rawPath);
                try {
                    File target = resolve(ctx, rawPath);
                    if (!target.exists()) {
                        throw new IOException("文件或文件夹不存在");
                    }
                    if (isRoot(ctx, target)) {
                        throw new IOException("不能删除存储根目录");
                    }
                    List<String> removed = new ArrayList<>();
                    if (!deleteTree(target, removed)) {
                        throw new IOException("删除失败，请确认权限或文件是否被占用");
                    }
                    for (String path : removed) {
                        forgetMedia(ctx, path);
                    }
                    invalidateIndex();
                    itemResult.put("ok", true);
                    deleted++;
                } catch (Exception e) {
                    itemResult.put("ok", false);
                    itemResult.put("message", messageOf(e));
                    failed++;
                }
                results.put(itemResult);
            }
        }
        JSONObject result = new JSONObject();
        result.put("ok", failed == 0);
        result.put("deleted", deleted);
        result.put("failed", failed);
        result.put("results", results);
        return result;
    }

    private static boolean deleteTree(File file, List<String> removed) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteTree(child, removed)) {
                        return false;
                    }
                }
            }
        }
        if (!file.delete()) {
            return false;
        }
        removed.add(file.getAbsolutePath());
        return true;
    }

    private static void forgetMedia(Context ctx, String path) {
        try {
            ContentResolver resolver = ctx.getContentResolver();
            resolver.delete(MediaStore.Files.getContentUri("external"),
                    MediaStore.MediaColumns.DATA + "=?", new String[]{path});
        } catch (Exception ignored) {
        }
    }

    private static void scanFile(Context ctx, File file) {
        try {
            MediaScannerConnection.scanFile(ctx, new String[]{file.getAbsolutePath()},
                    new String[]{mimeOf(file.getName())}, null);
        } catch (Exception ignored) {
        }
    }

    private static String sanitizeName(String rawName) {
        if (rawName == null) {
            return "";
        }
        String name = rawName.trim();
        StringBuilder out = new StringBuilder(name.length());
        boolean lastReplaced = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean invalid = c < 32 || c == '/' || c == '\\' || c == ':' || c == '*'
                    || c == '?' || c == '"' || c == '<' || c == '>' || c == '|';
            if (invalid) {
                if (!lastReplaced) {
                    out.append('_');
                    lastReplaced = true;
                }
            } else {
                out.append(c);
                lastReplaced = false;
            }
        }
        String result = out.toString().trim();
        while (result.endsWith(".")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.equals(".") || result.equals("..")) {
            return "";
        }
        if (result.length() > 180) {
            String ext = extension(result);
            if (!ext.isEmpty() && ext.length() + 1 < 180) {
                result = result.substring(0, 180 - ext.length() - 1) + "." + ext;
            } else {
                result = result.substring(0, 180);
            }
        }
        return result;
    }

    private static String uniqueName(File dir, String name) {
        if (!new File(dir, name).exists()) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            String candidate = base + " (" + i + ")" + ext;
            if (!new File(dir, candidate).exists()) {
                return candidate;
            }
        }
        return base + " (" + System.currentTimeMillis() + ")" + ext;
    }

    static JSONObject search(Context ctx, String rawQuery, int offset, int limit)
            throws Exception {
        return search(ctx, rawQuery, offset, limit, null);
    }

    /**
     * 在全部文件中搜索；scope 不为空时只匹配该文件夹内部（含子文件夹）。
     */
    static JSONObject search(Context ctx, String rawQuery, int offset, int limit, String rawScope)
            throws Exception {
        String query = rawQuery == null ? "" : rawQuery.trim();
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        File scope = null;
        String scopePrefix = null;
        if (rawScope != null && !rawScope.trim().isEmpty()) {
            scope = resolve(ctx, rawScope);
            if (!scope.exists()) {
                throw new IOException("文件夹不存在");
            }
            if (!scope.isDirectory()) {
                throw new IOException("这不是文件夹");
            }
            scopePrefix = scope.getCanonicalPath() + File.separator;
        }
        JSONObject result = new JSONObject();
        result.put("query", query);
        result.put("scope", scope == null ? "" : scope.getAbsolutePath());
        result.put("offset", safeOffset);
        result.put("limit", safeLimit);
        JSONArray items = new JSONArray();
        int[] counts = new int[5];
        result.put("kindCounts", new JSONObject()
                .put("folder", 0).put("image", 0).put("video", 0)
                .put("audio", 0).put("file", 0));
        result.put("items", items);
        result.put("allFiles", isAllFilesAccess(ctx));
        if (query.isEmpty()) {
            result.put("total", 0);
            result.put("indexed", 0);
            result.put("partial", false);
            return result;
        }
        Index index = getIndex(ctx);
        String needle = query.toLowerCase(Locale.ROOT);
        List<File> matches = new ArrayList<>();
        for (File file : index.items) {
            if (scopePrefix != null && !canonical(file).startsWith(scopePrefix)) {
                continue;
            }
            if (file.getName().toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(file);
                counts[kindIndex(kindOf(file))]++;
            }
        }
        Collections.sort(matches, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return compareNames(a, b);
            }
        });
        int end = Math.min(matches.size(), safeOffset + safeLimit);
        for (int i = Math.min(safeOffset, matches.size()); i < end; i++) {
            items.put(entry(ctx, matches.get(i)));
        }
        result.put("total", matches.size());
        result.put("indexed", index.items.size());
        result.put("partial", index.partial);
        JSONObject kindCounts = new JSONObject();
        kindCounts.put("folder", counts[0]);
        kindCounts.put("image", counts[1]);
        kindCounts.put("video", counts[2]);
        kindCounts.put("audio", counts[3]);
        kindCounts.put("file", counts[4]);
        result.put("kindCounts", kindCounts);
        return result;
    }

    /** 最近修改的文件，供文件管理器的「最近」视图使用。 */
    static JSONObject recent(Context ctx, int offset, int limit) throws Exception {
        Index index = getIndex(ctx);
        List<File> files = new ArrayList<>();
        for (File file : index.items) {
            if (file.isFile()) {
                files.add(file);
            }
        }
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int byDate = Long.compare(b.lastModified(), a.lastModified());
                return byDate != 0 ? byDate : compareNames(a, b);
            }
        });
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int start = Math.min(safeOffset, files.size());
        int end = Math.min(files.size(), start + safeLimit);
        JSONArray items = new JSONArray();
        for (int i = start; i < end; i++) {
            items.put(entry(ctx, files.get(i)));
        }
        JSONObject result = new JSONObject();
        result.put("items", items);
        result.put("total", files.size());
        result.put("offset", safeOffset);
        result.put("limit", safeLimit);
        result.put("indexed", index.items.size());
        result.put("partial", index.partial);
        result.put("allFiles", isAllFilesAccess(ctx));
        return result;
    }

    private static int kindIndex(String kind) {
        switch (kind) {
            case "folder":
                return 0;
            case "image":
                return 1;
            case "video":
                return 2;
            case "audio":
                return 3;
            default:
                return 4;
        }
    }

    private static final class Index {
        final List<File> items;
        final boolean partial;

        Index(List<File> items, boolean partial) {
            this.items = items;
            this.partial = partial;
        }
    }

    private static Index getIndex(Context ctx) {
        long now = System.currentTimeMillis();
        synchronized (INDEX_LOCK) {
            if (cachedIndex != null && now - cachedIndexAt < INDEX_TTL_MS) {
                return new Index(cachedIndex, cachedIndexPartial);
            }
            List<File> items = new ArrayList<>();
            // MediaStore already indexes the whole shared storage. Building the
            // search index from it is much faster than walking 100k+ files over
            // FUSE, and avoids returning a "partial" result after a few seconds.
            boolean complete = buildIndexFromMediaStore(ctx, items);
            boolean partial;
            if (complete) {
                partial = false;
            } else {
                items.clear();
                partial = buildIndex(ctx, items);
            }
            cachedIndex = items;
            cachedIndexAt = System.currentTimeMillis();
            cachedIndexPartial = partial;
            return new Index(items, partial);
        }
    }

    private static boolean buildIndexFromMediaStore(Context ctx, List<File> output) {
        List<File> roots = roots(ctx);
        Set<String> normalizedRoots = new HashSet<>();
        for (File root : roots) {
            String rootPath = canonical(root);
            normalizedRoots.add(rootPath.replace('\\', '/'));
        }
        Set<String> seen = new HashSet<>();
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    MediaStore.Files.getContentUri("external"),
                    new String[]{MediaStore.Files.FileColumns.DATA},
                    null, null, null);
            if (cursor == null) {
                return false;
            }
            int files = 0;
            while (cursor.moveToNext()) {
                String path = cursor.getString(0);
                if (path == null || path.isEmpty()) {
                    continue;
                }
                String normalized = path.replace('\\', '/');
                if (!underAnyRoot(normalized, normalizedRoots) || isExcludedPath(normalized)) {
                    continue;
                }
                if (seen.add(normalized)) {
                    output.add(new File(normalized));
                    files++;
                }
                // Add parent folders so folder search works without walking
                // the file system. Empty folders are supplied by the normal
                // folder listing (and by the BFS fallback when needed).
                // Path manipulation is kept purely string based: calling
                // getCanonicalPath() for every MediaStore row over FUSE can
                // block for minutes on large shared storage.
                int slash = normalized.lastIndexOf('/');
                while (slash > 0) {
                    String parentPath = normalized.substring(0, slash);
                    if (!underAnyRoot(parentPath, normalizedRoots)) {
                        break;
                    }
                    if (seen.add(parentPath)) {
                        output.add(new File(parentPath));
                    }
                    if (normalizedRoots.contains(parentPath)) {
                        break;
                    }
                    slash = parentPath.lastIndexOf('/');
                }
            }
            if (files == 0) {
                return false;
            }
            for (File root : roots) {
                String rootPath = canonical(root);
                if (seen.add(rootPath)) {
                    output.add(root);
                }
            }
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    private static boolean underAnyRoot(String path, Set<String> rootPaths) {
        for (String root : rootPaths) {
            if (path.equals(root) || path.startsWith(root + "/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExcludedPath(String normalizedPath) {
        if (normalizedPath.contains("/Android/data/")
                || normalizedPath.contains("/Android/obb/")) {
            return true;
        }
        String[] parts = normalizedPath.split("/");
        for (String part : parts) {
            if (part.startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean buildIndex(Context ctx, List<File> output) {
        long started = System.nanoTime();
        boolean partial = false;
        ArrayDeque<File> queue = new ArrayDeque<>();
        List<File> roots = roots(ctx);
        for (File root : roots) {
            if (root.isDirectory() && root.canRead()) {
                queue.add(root);
            } else {
                partial = true;
            }
        }
        outer:
        while (!queue.isEmpty()) {
            if (output.size() >= MAX_INDEX_ENTRIES
                    || (System.nanoTime() - started) / 1000000L > MAX_INDEX_MS) {
                partial = true;
                break;
            }
            File dir = queue.removeFirst();
            File[] children = dir.listFiles();
            if (children == null) {
                partial = true;
                continue;
            }
            int scanned = 0;
            for (File child : children) {
                if ((++scanned & 255) == 0) {
                    if ((System.nanoTime() - started) / 1000000L > MAX_INDEX_MS) {
                        partial = true;
                        break outer;
                    }
                }
                if (output.size() >= MAX_INDEX_ENTRIES) {
                    partial = true;
                    break outer;
                }
                String name = child.getName();
                if (name.startsWith(".")) {
                    continue;
                }
                String normalized = child.getAbsolutePath().replace('\\', '/');
                if (normalized.endsWith("/Android/data")
                        || normalized.endsWith("/Android/obb")) {
                    continue;
                }
                output.add(child);
                if (child.isDirectory()) {
                    queue.add(child);
                }
            }
        }
        return partial;
    }

    static void invalidateIndex() {
        synchronized (INDEX_LOCK) {
            cachedIndex = null;
        }
    }

    static int countNonMedia(Context ctx) {
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    MediaStore.Files.getContentUri("external"),
                    new String[]{MediaStore.Files.FileColumns._ID},
                    MediaStore.Files.FileColumns.MEDIA_TYPE + "=0",
                    null, null);
            return cursor == null ? 0 : cursor.getCount();
        } catch (Exception ignored) {
            return 0;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    static byte[] thumbnail(Context ctx, String rawPath, int size) throws Exception {
        File file = resolve(ctx, rawPath);
        if (!file.isFile()) {
            throw new IOException("文件不存在");
        }
        String kind = kindOf(file);
        if (!"image".equals(kind) && !"video".equals(kind)) {
            throw new IOException("仅支持图片或视频缩略图");
        }
        int wanted = Math.max(64, Math.min(size, 640));
        String cacheKey = file.getAbsolutePath() + ":" + file.lastModified() + ":" + wanted;
        byte[] cached = THUMB_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        Bitmap bitmap = null;
        if ("video".equals(kind)) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(file.getAbsolutePath());
                bitmap = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (Exception e) {
                bitmap = null;
            } finally {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                }
            }
            if (bitmap == null) {
                throw new IOException("无法读取视频缩略图");
            }
        } else {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw new IOException("无法读取图片");
            }
            int sample = 1;
            while (bounds.outWidth / sample > wanted * 2
                    || bounds.outHeight / sample > wanted * 2) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        }
        if (bitmap == null) {
            throw new IOException("无法读取图片");
        }
        float scale = Math.min(1f, (float) wanted / Math.max(bitmap.getWidth(), bitmap.getHeight()));
        if (scale < 1f) {
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, Math.round(bitmap.getWidth() * scale)),
                    Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
            if (scaled != bitmap) {
                bitmap.recycle();
            }
            bitmap = scaled;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out);
        bitmap.recycle();
        byte[] bytes = out.toByteArray();
        THUMB_CACHE.put(cacheKey, bytes);
        return bytes;
    }

    static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? "操作失败" : message;
    }
}
