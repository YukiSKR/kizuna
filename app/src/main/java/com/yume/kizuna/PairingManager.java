package com.yume.kizuna;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 电脑配对：电脑首次访问时生成 6 位配对码，通过通知和前台对话框显示；
 * 配对成功后签发长期令牌，令牌哈希持久化在 SharedPreferences 中。
 */
final class PairingManager {

    static final String COOKIE_CLIENT = "Kizuna_cid";
    static final String COOKIE_AUTH = "Kizuna_pair";
    static final long COOKIE_MAX_AGE = 315360000L; // 10 年

    private static final String PREFS = "Kizuna_pairing";
    private static final String KEY_TOKENS = "tokens";
    private static final String CHANNEL_ID = "Kizuna_pairing";
    private static final long CODE_TTL_MS = 5 * 60 * 1000L;
    private static final int MAX_ATTEMPTS = 5;
    private static final int MAX_PENDING = 32;
    private static final String ALPHABET = "0123456789abcdef";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface Listener {
        void onPairRequested(PendingRequest request);

        void onPairResolved(String clientId);
    }

    static final class PendingRequest {
        final String clientId;
        final String code;
        final String ip;
        final long createdAt;
        final long expiresAt;
        int attempts;

        PendingRequest(String clientId, String code, String ip, long createdAt, long expiresAt) {
            this.clientId = clientId;
            this.code = code;
            this.ip = ip;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
        }
    }

    static final class VerifyResult {
        final boolean ok;
        final String token;
        final String error;
        final int attemptsRemaining;
        final boolean needRefresh;

        private VerifyResult(boolean ok, String token, String error, int attemptsRemaining, boolean needRefresh) {
            this.ok = ok;
            this.token = token;
            this.error = error;
            this.attemptsRemaining = attemptsRemaining;
            this.needRefresh = needRefresh;
        }

        static VerifyResult success(String token) {
            return new VerifyResult(true, token, "", MAX_ATTEMPTS, false);
        }

        static VerifyResult fail(String error, int attemptsRemaining, boolean needRefresh) {
            return new VerifyResult(false, null, error, attemptsRemaining, needRefresh);
        }
    }

    private static PairingManager instance;

    private final Context app;
    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private final LinkedHashMap<String, PendingRequest> pending = new LinkedHashMap<String, PendingRequest>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();

    static synchronized PairingManager get(Context context) {
        if (instance == null) {
            instance = new PairingManager(context.getApplicationContext());
        }
        return instance;
    }

    private PairingManager(Context app) {
        this.app = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        createChannel();
    }

    static String newClientId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return hex(bytes);
    }

    static boolean isValidClientId(String id) {
        if (id == null || id.length() != 32) {
            return false;
        }
        for (int i = 0; i < id.length(); i++) {
            if (ALPHABET.indexOf(id.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /**
     * 某个电脑客户端第一次访问时创建配对码。相同 clientId 在有效期内复用同一个码，
     * 不会因为刷新配对页面就反复弹通知。
     */
    PendingRequest ensurePending(String clientId, String ip) {
        if (!isValidClientId(clientId)) {
            return null;
        }
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<String>();
        PendingRequest created = null;
        PendingRequest current;
        synchronized (lock) {
            cleanupLocked(now, expired);
            current = pending.get(clientId);
            if (current == null) {
                if (pending.size() >= MAX_PENDING) {
                    String oldestId = null;
                    long oldestAt = Long.MAX_VALUE;
                    for (Map.Entry<String, PendingRequest> e : pending.entrySet()) {
                        if (e.getValue().createdAt < oldestAt) {
                            oldestAt = e.getValue().createdAt;
                            oldestId = e.getKey();
                        }
                    }
                    if (oldestId != null) {
                        pending.remove(oldestId);
                        expired.add(oldestId);
                    }
                }
                current = new PendingRequest(clientId, newCode(), ip == null ? "" : ip, now, now + CODE_TTL_MS);
                pending.put(clientId, current);
                created = current;
            }
        }
        finishCleared(expired);
        if (created != null) {
            notifyRequested(created);
            postNotification(created);
        }
        return current;
    }

    PendingRequest getLatestPending() {
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<String>();
        PendingRequest latest = null;
        synchronized (lock) {
            cleanupLocked(now, expired);
            for (PendingRequest p : pending.values()) {
                if (latest == null || p.createdAt > latest.createdAt) {
                    latest = p;
                }
            }
        }
        finishCleared(expired);
        return latest;
    }

    VerifyResult verify(String clientId, String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim();
        if (!isValidClientId(clientId)) {
            return VerifyResult.fail("请刷新配对页面后重试", 0, true);
        }
        if (code.length() != 6 || !allDigits(code)) {
            return VerifyResult.fail("请输入 6 位数字配对码", 0, false);
        }

        long now = System.currentTimeMillis();
        List<String> cleared = new ArrayList<String>();
        VerifyResult result;
        synchronized (lock) {
            cleanupLocked(now, cleared);
            PendingRequest p = pending.get(clientId);
            if (p == null) {
                result = VerifyResult.fail("配对码已过期，请在电脑上刷新配对页面", 0, true);
            } else if (!constantTimeEquals(p.code, code)) {
                p.attempts++;
                if (p.attempts >= MAX_ATTEMPTS) {
                    pending.remove(clientId);
                    cleared.add(clientId);
                    result = VerifyResult.fail("尝试次数过多，请在电脑上刷新配对页面获取新的配对码", 0, true);
                } else {
                    result = VerifyResult.fail("配对码错误",
                            MAX_ATTEMPTS - p.attempts, false);
                }
            } else {
                pending.remove(clientId);
                cleared.add(clientId);
                String token = newToken();
                Set<String> stored = new HashSet<String>(
                        prefs.getStringSet(KEY_TOKENS, Collections.<String>emptySet()));
                stored.add(hashToken(token));
                prefs.edit().putStringSet(KEY_TOKENS, stored).commit();
                result = VerifyResult.success(token);
            }
        }
        finishCleared(cleared);
        return result;
    }

    boolean isPaired(String token) {
        if (token == null || token.length() < 20) {
            return false;
        }
        String hash = hashToken(token);
        synchronized (lock) {
            Set<String> stored = prefs.getStringSet(KEY_TOKENS, Collections.<String>emptySet());
            for (String s : stored) {
                if (constantTimeEquals(s, hash)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void cleanupLocked(long now, List<String> cleared) {
        List<String> gone = new ArrayList<String>();
        for (Map.Entry<String, PendingRequest> e : pending.entrySet()) {
            if (e.getValue().expiresAt <= now) {
                gone.add(e.getKey());
            }
        }
        for (String id : gone) {
            pending.remove(id);
            cleared.add(id);
        }
    }

    private void finishCleared(List<String> ids) {
        for (String id : ids) {
            cancelNotification(id);
            notifyResolved(id);
        }
    }

    private void notifyRequested(final PendingRequest request) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    l.onPairRequested(request);
                }
            }
        });
    }

    private void notifyResolved(final String clientId) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : listeners) {
                    l.onPairResolved(clientId);
                }
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "电脑配对请求",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("当电脑访问 Kizuna 时显示 6 位配对码");
            channel.enableVibration(true);
            nm.createNotificationChannel(channel);
        }
    }

    @SuppressWarnings("deprecation")
    private void postNotification(PendingRequest request) {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        Intent intent = new Intent(app, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(app, 0, intent, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(app, CHANNEL_ID)
                : new Notification.Builder(app);
        String from = request.ip == null || request.ip.isEmpty() ? "电脑" : "电脑 " + request.ip;
        b.setSmallIcon(R.drawable.ic_stat_photo)
                .setContentTitle("电脑请求配对")
                .setContentText("配对码 " + request.code + " · 5 分钟内有效")
                .setStyle(new Notification.BigTextStyle().bigText(
                        from + " 正在请求访问 Kizuna。\n配对码：" + request.code
                                + "\n请在电脑浏览器的配对页面输入此配对码，5 分钟内有效。"))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_EVENT);
        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_HIGH);
            b.setDefaults(Notification.DEFAULT_ALL);
        }
        nm.notify(notificationId(request.clientId), b.build());
    }

    private void cancelNotification(String clientId) {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(notificationId(clientId));
        }
    }

    private static int notificationId(String clientId) {
        return 2000 + (clientId.hashCode() & 0x3FFFFF);
    }

    private static String newCode() {
        return String.format(java.util.Locale.ROOT, "%06d", RANDOM.nextInt(1000000));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static String hashToken(String token) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean allDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            sb.append(ALPHABET.charAt(v >>> 4));
            sb.append(ALPHABET.charAt(v & 0x0F));
        }
        return sb.toString();
    }
}
