package com.yume.kizuna;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 手机剪贴板与网页剪贴板之间的桥接。
 *
 * Android 10 以后，应用不在前台时读取剪贴板会被系统拒绝。因此这里保留一份
 * 最近一次成功读取到的缓存，由 MainActivity 在前台时持续刷新；网页端可以
 * 随时拿到缓存，并明确标注来源，写入剪贴板则直接调用系统接口。
 */
public final class ClipboardBridge {
    public static final int MAX_TEXT = 200000;
    private static final String PREFS = "Kizuna_clipboard";
    private static final String KEY_TEXT = "text";
    private static final String KEY_AT = "updated_at";

    private ClipboardBridge() {
    }

    /** 在 Activity 前台时调用，缓存系统剪贴板最近的内容。 */
    public static void capture(Context context) {
        final Context app = context.getApplicationContext();
        String text = readSystem(app);
        if (text != null) {
            putCache(app, text);
        }
    }

    /** 直接读取系统剪贴板；系统拒绝、没有内容或超时返回 null。 */
    public static String readSystem(final Context context) {
        final Context app = context.getApplicationContext();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return readOnMain(app);
        }
        final AtomicReference<String> result = new AtomicReference<String>();
        final CountDownLatch latch = new CountDownLatch(1);
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                result.set(readOnMain(app));
                latch.countDown();
            }
        });
        try {
            if (!latch.await(1500, TimeUnit.MILLISECONDS)) {
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return result.get();
    }

    private static String readOnMain(Context app) {
        try {
            ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                return null;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return null;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(app);
            return cs == null ? null : cs.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 优先读取实时剪贴板，读不到时回退到缓存；都没有返回 null。 */
    public static String readBest(Context context) {
        final Context app = context.getApplicationContext();
        String live = readSystem(app);
        if (live != null) {
            putCache(app, live);
            return live;
        }
        return cached(app);
    }

    public static String cached(Context context) {
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sp.getString(KEY_TEXT, null);
    }

    public static long cachedAt(Context context) {
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sp.getLong(KEY_AT, 0L);
    }

    /** 写入系统剪贴板，成功后同步更新缓存。 */
    public static void write(final Context context, final String text) throws Exception {
        final Context app = context.getApplicationContext();
        final String value = text == null ? "" : text;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            writeOnMain(app, value);
            return;
        }
        final AtomicReference<Exception> error = new AtomicReference<Exception>();
        final CountDownLatch latch = new CountDownLatch(1);
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    writeOnMain(app, value);
                } catch (Exception e) {
                    error.set(e);
                } finally {
                    latch.countDown();
                }
            }
        });
        if (!latch.await(3, TimeUnit.SECONDS)) {
            throw new Exception("写入剪贴板超时");
        }
        if (error.get() != null) {
            throw error.get();
        }
    }

    private static void writeOnMain(Context app, String value) throws Exception {
        ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            throw new Exception("系统剪贴板不可用");
        }
        cm.setPrimaryClip(ClipData.newPlainText("Kizuna", value));
        putCache(app, value);
    }

    private static void putCache(Context app, String text) {
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_TEXT, text).putLong(KEY_AT, System.currentTimeMillis()).apply();
    }
}
