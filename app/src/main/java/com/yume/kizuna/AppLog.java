package com.yume.kizuna;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 简单的本地运行日志，保存在应用私有目录，可在设置页分享。 */
public final class AppLog {
    private static final String FILE_NAME = "kizuna.log";
    private static final long MAX_BYTES = 96 * 1024L;

    private AppLog() {
    }

    public static synchronized void add(Context context, String message) {
        if (context == null || message == null) return;
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(new Date());
            String line = time + "  " + message.replace('\n', ' ') + "\n";
            if (file.exists() && file.length() > MAX_BYTES) {
                File old = new File(file.getParentFile(), FILE_NAME + ".old");
                if (old.exists()) old.delete();
                file.renameTo(old);
            }
            FileOutputStream out = new FileOutputStream(file, true);
            try {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized String read(Context context) {
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            if (!file.exists()) return "";
            byte[] data = new byte[(int) Math.min(file.length(), 256 * 1024L)];
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            try {
                int off = 0;
                int n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) {
                    off += n;
                }
            } finally {
                in.close();
            }
            return new String(data, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    public static synchronized void clear(Context context) {
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            if (file.exists()) file.delete();
            File old = new File(file.getParentFile(), FILE_NAME + ".old");
            if (old.exists()) old.delete();
        } catch (Throwable ignored) {
        }
    }
}
