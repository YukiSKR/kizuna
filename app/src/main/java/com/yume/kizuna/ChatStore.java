package com.yume.kizuna;

import android.content.Context;
import android.os.Build;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 本机聊天：参考 PlainApp 的 Local Chat，把消息保存在手机应用私有目录，
 * 网页端和手机服务重启后都还能看到。
 */
public final class ChatStore {
    static final int MAX_MESSAGES = 500;
    static final int MAX_TEXT_LENGTH = 4000;
    private static final String FILE_NAME = "local-chat.json";

    private ChatStore() {
    }

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    private static synchronized JSONArray load(Context ctx) throws Exception {
        File f = file(ctx);
        if (!f.exists()) {
            JSONArray initial = new JSONArray();
            initial.put(welcome(ctx));
            save(ctx, initial);
            return initial;
        }
        String raw = readText(f);
        if (raw == null || raw.trim().isEmpty()) {
            return new JSONArray();
        }
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void save(Context ctx, JSONArray messages) throws Exception {
        File f = file(ctx);
        File temp = new File(ctx.getFilesDir(), FILE_NAME + ".tmp");
        String raw = messages.toString();
        FileOutputStream out = new FileOutputStream(temp);
        try {
            out.write(raw.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
        if (!temp.renameTo(f)) {
            // 某些文件系统不允许直接覆盖，退化为复制内容
            FileOutputStream fallback = new FileOutputStream(f);
            try {
                fallback.write(raw.getBytes(StandardCharsets.UTF_8));
                fallback.flush();
            } finally {
                fallback.close();
            }
            temp.delete();
        }
    }

    private static String readText(File f) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        FileInputStream input = new FileInputStream(f);
        try {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                bos.write(buffer, 0, n);
            }
        } finally {
            input.close();
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static JSONObject welcome(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", "welcome");
        o.put("sender", "phone");
        o.put("text", "欢迎使用 Kizuna 本机聊天！\n这里记录的内容保存在手机上，电脑刷新页面后仍然可以查看。");
        o.put("timestamp", System.currentTimeMillis());
        return o;
    }

    static synchronized JSONObject list(Context ctx) throws Exception {
        JSONArray messages = load(ctx);
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("device", Build.MODEL);
        res.put("messages", messages);
        res.put("total", messages.length());
        res.put("max", MAX_MESSAGES);
        return res;
    }

    static synchronized JSONObject add(Context ctx, String text, JSONObject attachment)
            throws Exception {
        return addInternal(ctx, text, attachment, "computer");
    }

    /** 手机端发送的消息与网页端共用同一份聊天记录。 */
    static synchronized JSONObject addFromPhone(Context ctx, String text, JSONObject attachment)
            throws Exception {
        return addInternal(ctx, text, attachment, "phone");
    }

    private static synchronized JSONObject addInternal(Context ctx, String text, JSONObject attachment,
                                                       String sender) throws Exception {
        String body = text == null ? "" : text.trim();
        if (body.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("消息过长（最多 " + MAX_TEXT_LENGTH + " 个字符）");
        }
        JSONObject safeAttachment = null;
        if (attachment != null) {
            String path = attachment.optString("path", "");
            if (path.isEmpty()) {
                throw new IllegalArgumentException("附件路径不能为空");
            }
            File file = FileLibrary.resolve(ctx, path);
            File uploadRoot = new File(Environment.getExternalStorageDirectory(), "download/Kizuna");
            String rootCanonical = uploadRoot.getCanonicalPath();
            String fileCanonical = file.getCanonicalPath();
            if (!fileCanonical.equals(rootCanonical)
                    && !fileCanonical.startsWith(rootCanonical + File.separator)) {
                throw new IllegalArgumentException("聊天附件只能来自 /sdcard/download/Kizuna");
            }
            if (!file.isFile()) {
                throw new IllegalArgumentException("附件不存在");
            }
            JSONObject entry = FileLibrary.entry(ctx, file);
            safeAttachment = new JSONObject();
            safeAttachment.put("name", entry.optString("name", file.getName()));
            safeAttachment.put("size", entry.optLong("size", file.length()));
            safeAttachment.put("path", fileCanonical);
            safeAttachment.put("category", FileLibrary.uploadCategory(file.getName()));
            safeAttachment.put("url", "/api/file?path="
                    + URLEncoder.encode(fileCanonical, "UTF-8").replace("+", "%20"));
            safeAttachment.put("thumbUrl", "/api/file-thumb?path="
                    + URLEncoder.encode(fileCanonical, "UTF-8").replace("+", "%20"));
        }
        if (body.isEmpty() && safeAttachment == null) {
            throw new IllegalArgumentException("消息内容不能为空");
        }

        JSONArray messages = load(ctx);
        JSONObject o = new JSONObject();
        o.put("id", Long.toString(System.currentTimeMillis(), 36) + "-" + messages.length());
        o.put("sender", sender);
        o.put("text", body);
        o.put("timestamp", System.currentTimeMillis());
        if (safeAttachment != null) {
            o.put("attachment", safeAttachment);
        }
        messages.put(o);
        while (messages.length() > MAX_MESSAGES) {
            messages = sliceFrom(messages, messages.length() - MAX_MESSAGES);
        }
        save(ctx, messages);
        return o;
    }

    private static JSONArray sliceFrom(JSONArray source, int start) throws Exception {
        JSONArray result = new JSONArray();
        for (int i = start; i < source.length(); i++) {
            result.put(source.get(i));
        }
        return result;
    }

    static synchronized void clear(Context ctx) throws Exception {
        save(ctx, new JSONArray());
    }
}
