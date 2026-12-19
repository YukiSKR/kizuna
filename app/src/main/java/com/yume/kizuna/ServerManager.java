package com.yume.kizuna;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 服务端全局状态（单例）。界面和前台服务都通过它来启停 HTTP 服务。
 */
public final class ServerManager {

    private static final String SETTINGS = "kizuna_settings";
    private static final String KEY_PORT = "server_port";

    public interface Listener {
        void onServerChanged();

        void onServerEvent(String message);
    }

    private static final Object LOCK = new Object();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static PhotoServer server;
    private static String url = "";
    private static String httpsUrl = "";
    private static String lastError = "";
    private static List<String> altUrls = Collections.emptyList();

    private ServerManager() {
    }

    /** 用户设置的首选端口；未设置或非法时返回 8088。 */
    public static int getPreferredPort(Context context) {
        try {
            int port = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
                    .getInt(KEY_PORT, PhotoServer.DEFAULT_PORT);
            return port >= 1024 && port <= 65535 ? port : PhotoServer.DEFAULT_PORT;
        } catch (Throwable ignored) {
            return PhotoServer.DEFAULT_PORT;
        }
    }

    public static void setPreferredPort(Context context, int port) {
        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException("端口需在 1024–65535 之间");
        }
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_PORT, port).commit();
    }

    public static boolean start(Context context) {
        synchronized (LOCK) {
            if (server != null && server.isRunning()) {
                return true;
            }
            lastError = "";
            altUrls = Collections.emptyList();

            final Context appCtx = context.getApplicationContext();
            final int preferredPort = getPreferredPort(appCtx);
            final PhotoServer s = new PhotoServer(appCtx, new PhotoServer.Callback() {
                @Override
                public void onEvent(String message) {
                    for (final Listener l : LISTENERS) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                l.onServerEvent(message);
                            }
                        });
                    }
                }
            });

            // 绑定端口属于网络操作，必须放到后台线程执行，
            // 否则 Android 会抛 NetworkOnMainThreadException 导致服务启动失败。
            final boolean[] ok = new boolean[]{false};
            final String[] startedUrl = new String[]{""};
            final String[] startedHttpsUrl = new String[]{""};
            final List<String> startedAlts = new ArrayList<String>();
            final String[] startedError = new String[]{""};
            Thread starter = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (s.start(preferredPort)) {
                            ok[0] = true;
                            List<String> ips = NetUtils.getLocalIps();
                            String host = ips.isEmpty() ? "127.0.0.1" : ips.get(0);
                            startedUrl[0] = "http://" + host + ":" + s.getPort();
                            if (s.getHttpsPort() > 0) {
                                startedHttpsUrl[0] = "https://" + host + ":" + s.getHttpsPort();
                            }
                            for (int i = 1; i < ips.size(); i++) {
                                startedAlts.add("http://" + ips.get(i) + ":" + s.getPort());
                            }
                        } else {
                            startedError[0] = s.getLastError();
                        }
                    } catch (Throwable t) {
                        ok[0] = false;
                        startedError[0] = t.getClass().getSimpleName()
                                + (t.getMessage() == null ? "" : "：" + t.getMessage());
                    }
                }
            }, "Kizuna-start");
            starter.start();
            try {
                starter.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            if (!ok[0]) {
                String err = startedError[0];
                if (err == null || err.isEmpty()) {
                    err = "无法在手机上创建服务端口";
                }
                lastError = err;
                try {
                    s.stop();
                } catch (Throwable ignored) {
                }
                notifyChanged();
                return false;
            }

            server = s;
            url = startedUrl[0];
            httpsUrl = startedHttpsUrl[0];
            altUrls = startedAlts;
            notifyChanged();
            return true;
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            if (server != null) {
                server.stop();
                server = null;
            }
            url = "";
            httpsUrl = "";
            lastError = "";
            altUrls = Collections.emptyList();
        }
        notifyChanged();
    }

    public static boolean isRunning() {
        return server != null && server.isRunning();
    }

    public static String getUrl() {
        return url;
    }

    public static String getHttpsUrl() {
        return httpsUrl == null ? "" : httpsUrl;
    }

    public static int getPort() {
        return server == null ? 0 : server.getPort();
    }

    /** 最近一次启动失败的原因，成功启动或停止后清空 */
    public static String getLastError() {
        return lastError == null ? "" : lastError;
    }

    /** 除首选地址外的其他可用地址（手机同时有多个局域网网卡时） */
    public static List<String> getAltUrls() {
        return altUrls == null ? Collections.<String>emptyList() : altUrls;
    }

    public static void addListener(Listener l) {
        if (!LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void notifyChanged() {
        for (final Listener l : LISTENERS) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    l.onServerChanged();
                }
            });
        }
    }
}
