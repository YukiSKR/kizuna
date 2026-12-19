package com.yume.kizuna;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/**
 * 手机端的局域网 HTTP 服务：负责提供网页、相册列表、缩略图、原图、上传、删除、打包下载。
 * 纯 ServerSocket 实现，不依赖任何第三方库。
 */
final class PhotoServer {

    static final int DEFAULT_PORT = 8088;
    private static final String TAG = "Kizuna";
    private static final int PORT_TRIES = 20;
    private static final int MAX_HEADER_LINE = 16 * 1024;
    private static final int MAX_JSON_BODY = 2 * 1024 * 1024;
    private static final String FAVICON_SVG = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 64 64\">"
            + "<defs><linearGradient id=\"g\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">"
            + "<stop offset=\"0\" stop-color=\"#5B7CFF\"/><stop offset=\"1\" stop-color=\"#2563EB\"/></linearGradient></defs>"
            + "<rect width=\"64\" height=\"64\" rx=\"18\" fill=\"url(#g)\"/>"
            + "<path d=\"M20 14h7v14.5L39.5 14H48L34.2 32 48.5 50H40L27 34.5V50h-7z\" fill=\"#fff\"/></svg>";

    interface Callback {
        void onEvent(String message);
    }

    private final Context ctx;
    private final PairingManager pairing;
    private final Callback callback;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final AtomicInteger activeClients = new AtomicInteger(0);

    private ServerSocket serverSocket;
    private SSLServerSocket httpsServerSocket;
    private Thread acceptThread;
    private Thread httpsAcceptThread;
    private volatile boolean running;
    private int port;
    private int httpsPort;
    private byte[] indexHtml;
    private byte[] pairHtml;
    private byte[] i18nJs;
    private long lastOpenEventAt;
    private long lastScreenEventAt;
    private long lastScreenStreamEventAt;
    private volatile String lastError = "";

    PhotoServer(Context ctx, Callback callback) {
        this.ctx = ctx;
        this.pairing = PairingManager.get(ctx);
        this.callback = callback;
    }

    // ------------------------------------------------------------------ 生命周期

    /**
     * 绑定端口并开始接受连接。
     * 注意：必须在后台线程调用（Android 禁止在主线程做网络操作，否则会抛 NetworkOnMainThreadException）。
     */
    boolean start() {
        return start(DEFAULT_PORT);
    }

    /**
     * 从用户设置的端口开始尝试绑定；端口被占用时顺延最多 20 个端口。
     */
    boolean start(int preferredPort) {
        if (running) {
            return true;
        }
        lastError = "";
        int base = preferredPort;
        if (base < 1024 || base > 65535) {
            base = DEFAULT_PORT;
        }
        int tries = Math.min(PORT_TRIES, 65536 - base);
        Throwable last = null;
        for (int p = base; p < base + tries; p++) {
            ServerSocket ss = null;
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(p));
                serverSocket = ss;
                port = p;
                last = null;
                break;
            } catch (Throwable e) {
                // 端口被占用、权限问题、主线程限制等都当作该端口不可用，继续尝试下一个端口
                last = e;
                if (ss != null) {
                    try {
                        ss.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (serverSocket == null) {
            String reason;
            if (last == null) {
                reason = "端口被占用";
            } else {
                reason = last.getMessage() == null || last.getMessage().isEmpty()
                        ? last.getClass().getSimpleName() : last.getMessage();
            }
            lastError = reason;
            emit("启动失败：" + reason);
            return false;
        }
        running = true;
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "Kizuna-accept");
        acceptThread.start();
        startHttps(base);
        return true;
    }

    private void startHttps(int httpBase) {
        try {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            InputStream in = ctx.getAssets().open("kizuna_https.p12");
            try {
                ks.load(in, "kizuna".toCharArray());
            } finally {
                in.close();
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(
                    KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, "kizuna".toCharArray());
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(kmf.getKeyManagers(), null, null);
            int tries = Math.min(PORT_TRIES, 65536 - httpBase - 1);
            for (int p = httpBase + 1; p <= httpBase + tries; p++) {
                SSLServerSocket ss = null;
                try {
                    ss = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket();
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(p));
                    httpsServerSocket = ss;
                    httpsPort = p;
                    break;
                } catch (Throwable e) {
                    if (ss != null) {
                        try {
                            ss.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            if (httpsServerSocket != null) {
                httpsAcceptThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        while (running) {
                            try {
                                final SSLSocket socket = (SSLSocket) httpsServerSocket.accept();
                                pool.execute(new Runnable() {
                                    @Override
                                    public void run() {
                                        handle(socket);
                                    }
                                });
                            } catch (Exception e) {
                                if (!running) break;
                            }
                        }
                    }
                }, "Kizuna-accept-tls");
                httpsAcceptThread.start();
            }
        } catch (Throwable e) {
            httpsPort = 0;
            Log.w(TAG, "HTTPS 启动失败: " + e.getMessage());
        }
    }

    String getLastError() {
        return lastError;
    }

    void stop() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Exception ignored) {
        }
        try {
            if (httpsServerSocket != null) {
                httpsServerSocket.close();
            }
        } catch (Exception ignored) {
        }
        serverSocket = null;
        httpsServerSocket = null;
        pool.shutdownNow();
    }

    boolean isRunning() {
        return running;
    }

    int getPort() {
        return port;
    }

    int getHttpsPort() {
        return httpsPort;
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket socket = serverSocket.accept();
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        handle(socket);
                    }
                });
            } catch (Exception e) {
                if (!running) {
                    break;
                }
            }
        }
    }

    private void emit(String message) {
        if (callback != null) {
            try {
                callback.onEvent(message);
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 连接处理

    private void handle(Socket socket) {
        activeClients.incrementAndGet();
        TrackingOutputStream out = null;
        try {
            socket.setSoTimeout(30000);
            socket.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 64 * 1024);
            out = new TrackingOutputStream(new BufferedOutputStream(socket.getOutputStream(), 64 * 1024));

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendJson(out, 400, error("请求格式错误"));
                return;
            }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String target = parts[1];

            Map<String, String> headers = new HashMap<String, String>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    headers.put(line.substring(0, idx).trim().toLowerCase(Locale.ROOT),
                            line.substring(idx + 1).trim());
                }
            }

            long contentLength = parseLong(headers.get("content-length"), -1);

            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }
            Map<String, String> params = parseQuery(query);

            InputStream body = contentLength > 0
                    ? new LimitedInputStream(in, contentLength)
                    : new ByteArrayInputStream(new byte[0]);

            String remoteIp = socket.getInetAddress() == null ? "" : socket.getInetAddress().getHostAddress();
            dispatch(method, path, params, headers, body, contentLength, out, remoteIp);
            out.flush();
        } catch (Throwable e) {
            // 记录日志，并尽量给浏览器返回一个明确的错误，而不是直接断开连接
            Log.e(TAG, "处理请求失败", e);
            try {
                if (out != null && !out.written) {
                    sendJson(out, 500, error("服务器内部错误：" + describe(e)));
                    out.flush();
                }
            } catch (Exception ignored) {
            }
        } finally {
            activeClients.decrementAndGet();
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String describe(Throwable e) {
        String msg = e.getMessage();
        return e.getClass().getSimpleName() + (msg == null || msg.isEmpty() ? "" : "：" + msg);
    }

    private void dispatch(String method, String path, Map<String, String> params,
                          Map<String, String> headers, InputStream body, long contentLength,
                          OutputStream out, String remoteIp) throws Exception {
        boolean isGet = "GET".equals(method) || "HEAD".equals(method);
        boolean isHead = "HEAD".equals(method);
        String authToken = cookieValue(headers, PairingManager.COOKIE_AUTH);
        PairingManager.Device device = pairing.authenticate(authToken, remoteIp);
        boolean paired = device != null;

        // ---- 无需配对即可访问的资源
        if (path.equals("/favicon.ico")) {
            sendBytes(out, 200, "image/svg+xml", FAVICON_SVG.getBytes(StandardCharsets.UTF_8),
                    "Cache-Control: public, max-age=86400\r\n", isHead);
            return;
        }
        if (path.equals("/api/health")) {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("port", port);
            if (httpsPort > 0) {
                o.put("https_port", httpsPort);
            }
            sendJson(out, 200, o);
            return;
        }
        if (path.equals("/i18n.js")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            sendBytes(out, 200, "application/javascript; charset=utf-8", i18nJs(),
                    "Cache-Control: no-store\r\n", isHead);
            return;
        }
        if (path.equals("/pair") || path.equals("/pair.html")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            if (paired) {
                sendRedirect(out, "/", "");
                return;
            }
            String cid = cookieValue(headers, PairingManager.COOKIE_CLIENT);
            String extra = "";
            if (!PairingManager.isValidClientId(cid)) {
                cid = PairingManager.newClientId();
                extra = cookieHeader(PairingManager.COOKIE_CLIENT, cid);
            }
            if (pairing.ensurePending(cid, remoteIp) == null) {
                sendJson(out, 400, error("配对会话无效，请刷新页面重试"));
                return;
            }
            sendBytes(out, 200, "text/html; charset=utf-8", localizedHtml(pairHtml()),
                    extra + "Cache-Control: no-store\r\n", isHead);
            return;
        }
        if (path.equals("/api/pair")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            handlePairApi(headers, body, out, remoteIp);
            return;
        }

        // ---- 网页
        if (path.equals("/") || path.equals("/index.html")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            if (!paired) {
                String cid = cookieValue(headers, PairingManager.COOKIE_CLIENT);
                String extra = "";
                if (!PairingManager.isValidClientId(cid)) {
                    cid = PairingManager.newClientId();
                    extra = cookieHeader(PairingManager.COOKIE_CLIENT, cid);
                }
                if (pairing.ensurePending(cid, remoteIp) == null) {
                    sendJson(out, 400, error("配对会话无效，请刷新页面重试"));
                    return;
                }
                sendRedirect(out, "/pair", extra);
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastOpenEventAt > 3000) {
                lastOpenEventAt = now;
                emit("电脑打开了相册页面");
            }
            sendBytes(out, 200, "text/html; charset=utf-8", localizedHtml(indexHtml()), "Cache-Control: no-store\r\n", isHead);
            return;
        }

        // 除配对入口与健康检查外，其余页面和接口都必须先完成配对
        if (!paired) {
            JSONObject denied = error("需要配对码才能访问");
            denied.put("pair_required", true);
            denied.put("pair_url", "/pair");
            sendJson(out, 401, denied);
            return;
        }

        // ---- 基础信息
        if (path.equals("/api/info")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            JSONObject info = new JSONObject();
            info.put("app", "Kizuna");
        info.put("version", "1.2");
            info.put("device", Build.MODEL);
            info.put("brand", Build.BRAND);
            info.put("android", Build.VERSION.RELEASE);
            info.put("photos", PhotoStore.countPhotos(ctx));
            info.put("videos", MediaLibrary.countVideos(ctx));
            info.put("audios", MediaLibrary.countAudios(ctx));
            info.put("files", FileLibrary.countNonMedia(ctx));
            info.put("port", port);
            info.put("url", "http://" + NetUtils.getLocalIp() + ":" + port);
            if (httpsPort > 0) {
                info.put("https_url", "https://" + NetUtils.getLocalIp() + ":" + httpsPort);
                info.put("https_port", httpsPort);
            }
            info.put("client_name", device.name);
            info.put("permissions", device.toPermissionsJson());
            info.put("language", appLanguage());
            sendJson(out, 200, info);
            return;
        }

        // 网页在线心跳：认证时已经刷新 lastSeenAt，这里只需返回成功
        if (path.equals("/api/presence")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("online", true);
            o.put("serverTime", System.currentTimeMillis());
            sendJson(out, 200, o);
            return;
        }

        // 按设备权限拦截接口；网页本身与 /api/info、/api/presence 始终可访问
        String requiredScope = requiredScope(path);
        if (requiredScope != null && !hasAnyScope(device, requiredScope)) {
            String firstScope = requiredScope.split("\\|")[0];
            JSONObject denied = error("当前设备没有「" + PairingManager.permissionLabel(firstScope)
                    + "」权限，请在手机的服务页设备管理中开启");
            denied.put("permission_required", firstScope);
            sendJson(out, 403, denied);
            return;
        }

        // ---- 网页投屏与远程控制（依赖手机端授权；所有请求都已通过配对校验）
        if (path.equals("/api/screen/status")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            sendScreenStatus(out);
            return;
        }

        if (path.equals("/api/screen/stream")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            serveScreenStream(out, headers, isHead);
            return;
        }

        if (path.equals("/api/screen/control")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            handleScreenControl(out, body);
            return;
        }

        if (path.equals("/api/screen/stop")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            ScreenCaptureManager.get(ctx).stop();
            emit("电脑停止了投屏");
            JSONObject o = new JSONObject();
            o.put("ok", true);
            sendJson(out, 200, o);
            return;
        }

        // ---- 相册列表
        if (path.equals("/api/photos")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            int offset = (int) parseLong(params.get("offset"), 0);
            int limit = (int) parseLong(params.get("limit"), 60);
            String sort = params.get("sort");
            long from = parseLong(params.get("from"), 0L);
            long to = parseLong(params.get("to"), 0L);
            sendJson(out, 200, PhotoStore.listPhotos(ctx, offset, limit, sort, from, to));
            return;
        }

        // ---- 缩略图
        if (path.startsWith("/api/thumb/")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            long id = parseId(path.substring("/api/thumb/".length()));
            if (id <= 0) {
                sendJson(out, 400, error("照片 ID 无效"));
                return;
            }
            int size = (int) parseLong(params.get("size"), 400);
            byte[] data = PhotoStore.thumbnail(ctx, id, size);
            if (data == null) {
                sendJson(out, 404, error("无法生成缩略图"));
                return;
            }
            sendBytes(out, 200, "image/jpeg", data, "Cache-Control: private, max-age=600\r\n", isHead);
            return;
        }

        // ---- 原图 / 下载
        if (path.startsWith("/api/photo/") || path.startsWith("/api/download/")) {
            boolean attachment = path.startsWith("/api/download/");
            String rest = attachment
                    ? path.substring("/api/download/".length())
                    : path.substring("/api/photo/".length());
            long id = parseId(rest);
            if (id <= 0) {
                sendJson(out, 400, error("照片 ID 无效"));
                return;
            }
            if ("DELETE".equals(method)) {
                handleDelete(out, id);
                return;
            }
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            servePhoto(out, id, attachment, headers, isHead);
            return;
        }

        // ---- 上传（电脑 -> 手机）
        if (path.equals("/api/upload")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            if (contentLength <= 0) {
                sendJson(out, 400, error("文件内容为空"));
                return;
            }
            if (contentLength > PhotoStore.MAX_UPLOAD_BYTES) {
                sendJson(out, 413, error("文件过大，单张图片最大 300MB"));
                return;
            }
            String name = params.get("name");
            if (name == null || name.isEmpty()) {
                name = headers.get("x-file-name");
            }
            String mime = headers.get("content-type");
            try {
                JSONObject saved = PhotoStore.saveUpload(ctx, name, mime, body, contentLength);
                emit("电脑上传了 " + saved.optString("name"));
                sendJson(out, 200, saved);
            } catch (IOException e) {
                sendJson(out, 400, error(e.getMessage() == null ? "上传失败" : e.getMessage()));
            }
            return;
        }

        // ---- 打包下载
        if (path.equals("/api/zip")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            List<Long> ids = readIds(body);
            if (ids.isEmpty()) {
                sendJson(out, 400, error("请选择要下载的照片"));
                return;
            }
            String zipName = "Kizuna_" + ids.size() + "张照片.zip";
            writeStreamHeaders(out, 200, "application/zip", -1,
                    "Content-Disposition: " + contentDisposition(true, zipName) + "\r\n");
            try {
                PhotoStore.writeZip(ctx, ids, out);
            } catch (Exception ignored) {
            }
            emit("电脑打包下载了 " + ids.size() + " 张照片");
            return;
        }

        // ---- 批量删除
        if (path.equals("/api/delete")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            List<Long> ids = readIds(body);
            JSONArray results = new JSONArray();
            int okCount = 0;
            String firstMessage = null;
            for (Long id : ids) {
                JSONObject r = PhotoStore.delete(ctx, id);
                if (r.optBoolean("ok")) {
                    okCount++;
                } else if (firstMessage == null) {
                    firstMessage = r.optString("message");
                }
                results.put(r);
            }
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("deleted", okCount);
            res.put("failed", ids.size() - okCount);
            res.put("message", firstMessage == null ? "" : firstMessage);
            res.put("results", results);
            if (okCount > 0) {
                emit("电脑删除了 " + okCount + " 张照片");
            }
            sendJson(out, 200, res);
            return;
        }

        // ---- 图片 / 视频 / 音频 统一接口
        if (path.equals("/api/media")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            String kind = normalizeKind(params.get("kind"));
            if (kind == null) {
                sendJson(out, 400, error("kind 参数无效，可选 image / video / audio"));
                return;
            }
            int offset = (int) parseLong(params.get("offset"), 0);
            int limit = (int) parseLong(params.get("limit"), 60);
            String sort = params.get("sort");
            long from = parseLong(params.get("from"), 0L);
            long to = parseLong(params.get("to"), 0L);
            sendJson(out, 200, listMedia(kind, offset, limit, sort, from, to));
            return;
        }

        // ---- 视频缩略图
        if (path.startsWith("/api/media-thumb/")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            String rest = path.substring("/api/media-thumb/".length());
            int slash = rest.indexOf('/');
            if (slash <= 0) {
                sendJson(out, 400, error("媒体地址无效"));
                return;
            }
            String kind = normalizeKind(rest.substring(0, slash));
            long id = parseId(rest.substring(slash + 1));
            if (kind == null || id <= 0) {
                sendJson(out, 400, error("媒体 ID 无效"));
                return;
            }
            int size = (int) parseLong(params.get("size"), 400);
            byte[] data = "image".equals(kind)
                    ? PhotoStore.thumbnail(ctx, id, size)
                    : MediaLibrary.thumbnail(ctx, kind, id, size);
            if (data == null) {
                sendJson(out, 404, error("该媒体没有缩略图"));
                return;
            }
            sendBytes(out, 200, "image/jpeg", data, "Cache-Control: private, max-age=600\r\n", isHead);
            return;
        }

        // ---- 媒体流（支持 Range；视频拖动进度、音频播放都依赖它） / 单个删除
        if (path.startsWith("/api/media/") || path.startsWith("/api/media-download/")) {
            boolean attachment = path.startsWith("/api/media-download/");
            String rest = attachment
                    ? path.substring("/api/media-download/".length())
                    : path.substring("/api/media/".length());
            int slash = rest.indexOf('/');
            if (slash <= 0) {
                sendJson(out, 400, error("媒体地址无效"));
                return;
            }
            String kind = normalizeKind(rest.substring(0, slash));
            long id = parseId(rest.substring(slash + 1));
            if (kind == null || id <= 0) {
                sendJson(out, 400, error("媒体 ID 无效"));
                return;
            }
            if ("DELETE".equals(method)) {
                handleDeleteMedia(out, kind, id);
                return;
            }
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            serveMedia(out, kind, id, attachment, headers, isHead);
            return;
        }

        // ---- 媒体上传（电脑 -> 手机）
        if (path.equals("/api/media-upload")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            String kind = normalizeKind(params.get("kind"));
            if (kind == null) {
                sendJson(out, 400, error("kind 参数无效，可选 image / video / audio"));
                return;
            }
            if (contentLength <= 0) {
                sendJson(out, 400, error("文件内容为空"));
                return;
            }
            if (contentLength > MediaLibrary.MAX_UPLOAD_BYTES) {
                sendJson(out, 413, error("文件过大，单个文件最大 300MB"));
                return;
            }
            String name = params.get("name");
            if (name == null || name.isEmpty()) {
                name = headers.get("x-file-name");
            }
            String mime = headers.get("content-type");
            try {
                JSONObject saved;
                if ("image".equals(kind)) {
                    saved = PhotoStore.saveUpload(ctx, name, mime, body, contentLength);
                    decorateImage(saved);
                } else {
                    saved = MediaLibrary.saveUpload(ctx, kind, name, mime, body, contentLength);
                }
                emit("电脑上传了 " + saved.optString("name"));
                sendJson(out, 200, saved);
            } catch (IOException e) {
                sendJson(out, 400, error(e.getMessage() == null ? "上传失败" : e.getMessage()));
            }
            return;
        }

        // ---- 媒体打包下载
        if (path.equals("/api/media-zip")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            JSONObject payload = readJsonObject(body);
            String kind = normalizeKind(payload == null ? null : payload.optString("kind", ""));
            if (kind == null) {
                sendJson(out, 400, error("kind 参数无效"));
                return;
            }
            List<Long> ids = idsFromJson(payload, "ids");
            if (ids.isEmpty()) {
                sendJson(out, 400, error("请选择要下载的" + kindNoun(kind)));
                return;
            }
            String zipName = "Kizuna_" + ids.size() + kindUnit(kind) + ".zip";
            writeStreamHeaders(out, 200, "application/zip", -1,
                    "Content-Disposition: " + contentDisposition(true, zipName) + "\r\n");
            try {
                if ("image".equals(kind)) {
                    PhotoStore.writeZip(ctx, ids, out);
                } else {
                    MediaLibrary.writeZip(ctx, kind, ids, out);
                }
            } catch (Exception ignored) {
            }
            emit("电脑打包下载了 " + ids.size() + " 个" + kindNoun(kind));
            return;
        }

        // ---- 媒体批量删除
        if (path.equals("/api/media-delete")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            JSONObject payload = readJsonObject(body);
            String kind = normalizeKind(payload == null ? null : payload.optString("kind", ""));
            if (kind == null) {
                sendJson(out, 400, error("kind 参数无效"));
                return;
            }
            List<Long> ids = idsFromJson(payload, "ids");
            JSONArray results = new JSONArray();
            int okCount = 0;
            String firstMessage = null;
            for (Long id : ids) {
                JSONObject r = deleteOne(kind, id);
                if (r.optBoolean("ok")) {
                    okCount++;
                } else if (firstMessage == null) {
                    firstMessage = r.optString("message");
                }
                results.put(r);
            }
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("deleted", okCount);
            res.put("failed", ids.size() - okCount);
            res.put("message", firstMessage == null ? "" : firstMessage);
            res.put("results", results);
            if (okCount > 0) {
                emit("电脑删除了 " + okCount + " 个" + kindNoun(kind));
            }
            sendJson(out, 200, res);
            return;
        }

        // ---- 手机文件夹：根目录、列表与操作
        if (path.equals("/api/files/roots")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            try {
                sendJson(out, 200, FileLibrary.rootsJson(ctx));
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files/recent")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            int offset = (int) parseLong(params.get("offset"), 0);
            int limit = (int) parseLong(params.get("limit"), 80);
            try {
                sendJson(out, 200, FileLibrary.recent(ctx, offset, limit));
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            int offset = (int) parseLong(params.get("offset"), 0);
            int limit = (int) parseLong(params.get("limit"), 200);
            String sort = params.get("sort");
            String hidden = params.get("showHidden");
            boolean showHidden = "1".equals(hidden) || "true".equals(hidden);
            try {
                sendJson(out, 200,
                        FileLibrary.list(ctx, params.get("path"), offset, limit, sort, showHidden));
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files/upload")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            if (contentLength <= 0) {
                sendJson(out, 400, error("文件内容为空"));
                return;
            }
            if (contentLength > FileLibrary.MAX_UPLOAD_BYTES) {
                sendJson(out, 413, error("文件过大，单个文件最大 300MB"));
                return;
            }
            String name = params.get("name");
            if (name == null || name.isEmpty()) {
                name = headers.get("x-file-name");
            }
            try {
                String targetDir = params.get("path");
                JSONObject saved = (targetDir == null || targetDir.trim().isEmpty())
                        ? FileLibrary.saveUploadAuto(ctx, name, body, contentLength)
                        : FileLibrary.saveUpload(ctx, targetDir, name, body, contentLength);
                emit("电脑上传了文件 " + saved.optString("name")
                        + (saved.has("category") ? "（" + saved.optString("category") + "）" : ""));
                sendJson(out, 200, saved);
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files/mkdir")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            try {
                JSONObject payload = readJsonObject(body);
                if (payload == null) {
                    sendJson(out, 400, error("请求内容无效"));
                    return;
                }
                JSONObject made = FileLibrary.mkdir(ctx, payload.optString("path", ""),
                        payload.optString("name", ""));
                emit("电脑新建了文件夹 " + made.optString("name"));
                sendJson(out, 200, made);
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files/rename")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            try {
                JSONObject payload = readJsonObject(body);
                if (payload == null) {
                    sendJson(out, 400, error("请求内容无效"));
                    return;
                }
                JSONObject renamed = FileLibrary.rename(ctx, payload.optString("path", ""),
                        payload.optString("name", ""));
                emit("电脑重命名了文件 " + renamed.optString("name"));
                sendJson(out, 200, renamed);
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/files/delete")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            try {
                JSONObject payload = readJsonObject(body);
                JSONArray paths = payload == null ? null : payload.optJSONArray("paths");
                if (paths == null || paths.length() == 0) {
                    sendJson(out, 400, error("请选择要删除的文件"));
                    return;
                }
                JSONObject res = FileLibrary.deleteMany(ctx, paths);
                int deleted = res.optInt("deleted", 0);
                if (deleted > 0) {
                    emit("电脑删除了 " + deleted + " 个文件");
                }
                sendJson(out, 200, res);
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        // ---- 文件原流（支持 Range） / 图片缩略图
        if (path.equals("/api/file") || path.equals("/api/file-download")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            boolean attachment = path.endsWith("file-download");
            try {
                File file = FileLibrary.resolve(ctx, params.get("path"));
                if (!file.exists()) {
                    sendJson(out, 404, error("文件不存在"));
                    return;
                }
                if (!file.isFile()) {
                    sendJson(out, 400, error("不能下载文件夹"));
                    return;
                }
                if (!file.canRead()) {
                    sendJson(out, 403, error("无法读取该文件，请先在手机上开启「所有文件访问权限」"));
                    return;
                }
                serveFile(out, file, attachment, headers, isHead);
            } catch (IOException e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        if (path.equals("/api/file-thumb")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            int size = (int) parseLong(params.get("size"), 400);
            try {
                byte[] data = FileLibrary.thumbnail(ctx, params.get("path"), size);
                sendBytes(out, 200, "image/jpeg", data,
                        "Cache-Control: private, max-age=600\r\n", isHead);
            } catch (Exception e) {
                sendJson(out, 404, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        // ---- 全局搜索：同时覆盖文件夹、图片、视频、音频与其它文件
        if (path.equals("/api/search")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            int offset = (int) parseLong(params.get("offset"), 0);
            int limit = (int) parseLong(params.get("limit"), 80);
            try {
                sendJson(out, 200, FileLibrary.search(ctx, params.get("q"), offset, limit,
                        params.get("scope")));
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        // ---- 剪贴板共享
        if (path.equals("/api/clipboard") || path.equals("/api/clipboard/clear")) {
            handleClipboardApi(method, path, body, out);
            return;
        }

        // ---- 局域网无线 ADB（通过本机无线调试端口连接 adbd）
        if (path.equals("/api/adb/status") || path.startsWith("/api/adb/")) {
            handleAdbApi(method, path, body, out, isGet);
            return;
        }

        // ---- 本机聊天（消息保存在手机应用目录）
        if (path.equals("/api/chat/messages") || path.equals("/api/chat/clear")) {
            handleChatApi(method, path, body, out);
            return;
        }

        sendJson(out, 404, error("接口不存在：" + path));
    }

    private void handleChatApi(String method, String path, InputStream body, OutputStream out)
            throws Exception {
        if (path.equals("/api/chat/messages")) {
            if ("GET".equals(method) || "HEAD".equals(method)) {
                sendJson(out, 200, ChatStore.list(ctx));
                return;
            }
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            JSONObject payload = readJsonObject(body);
            if (payload == null) {
                sendJson(out, 400, error("请求体不是有效的 JSON"));
                return;
            }
            try {
                JSONObject message = ChatStore.add(ctx, payload.optString("text", ""),
                        payload.optJSONObject("attachment"));
                JSONObject res = ChatStore.list(ctx);
                res.put("message", message);
                sendJson(out, 200, res);
                emit("电脑发送了一条聊天消息");
            } catch (IllegalArgumentException e) {
                sendJson(out, 400, error(e.getMessage()));
            } catch (Exception e) {
                sendJson(out, 400, error("保存聊天消息失败：" + FileLibrary.messageOf(e)));
            }
            return;
        }
        if (path.equals("/api/chat/clear")) {
            if (!"POST".equals(method)) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            ChatStore.clear(ctx);
            sendJson(out, 200, ChatStore.list(ctx));
            emit("电脑清空了本机聊天");
            return;
        }
        sendJson(out, 404, error("接口不存在：" + path));
    }

    private void handleClipboardApi(String method, String path, InputStream body, OutputStream out)
            throws Exception {
        if ("GET".equals(method) || "HEAD".equals(method)) {
            String live = ClipboardBridge.readSystem(ctx);
            String text = live != null ? live : ClipboardBridge.cached(ctx);
            boolean readable = live != null;
            if (text == null) {
                text = "";
            }
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("text", text);
            o.put("length", text.length());
            o.put("source", readable ? "phone" : (text.isEmpty() ? "empty" : "cache"));
            o.put("readable", readable);
            o.put("updatedAt", ClipboardBridge.cachedAt(ctx));
            o.put("max", ClipboardBridge.MAX_TEXT);
            o.put("history", ClipboardBridge.history(ctx));
            sendJson(out, 200, o);
            return;
        }
        if (!"POST".equals(method)) {
            sendJson(out, 405, error("不支持的请求方法"));
            return;
        }
        JSONObject payload = readJsonObject(body);
        if (path.endsWith("/clear")
                || (payload != null && "clear".equals(payload.optString("action", "")))) {
            ClipboardBridge.clearHistory(ctx);
            JSONObject cleared = new JSONObject();
            cleared.put("ok", true);
            cleared.put("history", new JSONArray());
            sendJson(out, 200, cleared);
            return;
        }
        if (payload == null || !payload.has("text")) {
            sendJson(out, 400, error("请求体需要包含 text 字段"));
            return;
        }
        String text = payload.optString("text", "");
        if (text == null) {
            text = "";
        }
        if (text.length() > ClipboardBridge.MAX_TEXT) {
            sendJson(out, 400, error("剪贴板内容过长（最多 " + ClipboardBridge.MAX_TEXT + " 个字符）"));
            return;
        }
        ClipboardBridge.write(ctx, text);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("text", text);
        o.put("length", text.length());
        o.put("source", "computer");
        o.put("updatedAt", ClipboardBridge.cachedAt(ctx));
        o.put("history", ClipboardBridge.history(ctx));
        sendJson(out, 200, o);
        emit("电脑更新了手机剪贴板");
    }

    private void handleAdbApi(String method, String path, InputStream body,
                              OutputStream out, boolean isGet) throws Exception {
        if (path.equals("/api/adb/status")) {
            if (!isGet) {
                sendJson(out, 405, error("不支持的请求方法"));
                return;
            }
            try {
                JSONObject status = AdbBridge.get(ctx).status();
                status.put("preview", false);
                sendJson(out, 200, status);
            } catch (Exception e) {
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("available", false);
                o.put("connected", false);
                o.put("granted", false);
                o.put("running", false);
                o.put("mode", "shizuku");
                o.put("message", "Shizuku 初始化失败：" + FileLibrary.messageOf(e));
                sendJson(out, 200, o);
            }
            return;
        }
        if (!"POST".equals(method)) {
            sendJson(out, 405, error("不支持的请求方法"));
            return;
        }
        AdbBridge adb;
        try {
            adb = AdbBridge.get(ctx);
        } catch (Exception e) {
            sendJson(out, 500, error("Shizuku 初始化失败：" + FileLibrary.messageOf(e)));
            return;
        }
        if (path.equals("/api/adb/disconnect")) {
            JSONObject o = adb.status();
            o.put("message", "Shizuku 权限由系统管理，无需断开连接");
            sendJson(out, 200, o);
            return;
        }
        if (path.equals("/api/adb/request")) {
            try {
                adb.requestPermission();
                JSONObject o = adb.status();
                o.put("requested", true);
                o.put("preview", false);
                sendJson(out, 200, o);
                emit("电脑申请了 Shizuku 权限");
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }
        if (path.equals("/api/adb/pair") || path.equals("/api/adb/connect")) {
            sendJson(out, 410, error("ADB 已改用 Shizuku，无需配对或连接"));
            return;
        }

        JSONObject payload = readJsonObject(body);
        if (payload == null) {
            sendJson(out, 400, error("请求体不是有效的 JSON"));
            return;
        }

        if (path.equals("/api/adb/exec")) {
            String command = payload.optString("command", "");
            try {
                JSONObject result = adb.execute(command);
                sendJson(out, 200, result);
                emit("电脑通过 Shizuku 执行了 ADB 命令");
            } catch (IllegalArgumentException e) {
                sendJson(out, 400, error(e.getMessage()));
            } catch (Exception e) {
                sendJson(out, 400, error(FileLibrary.messageOf(e)));
            }
            return;
        }

        sendJson(out, 404, error("接口不存在：" + path));
    }

    private void sendScreenStatus(OutputStream out) throws Exception {
        ScreenCaptureManager capture = ScreenCaptureManager.get(ctx);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("running", capture.isRunning());
        o.put("available", true);
        o.put("accessibilityEnabled", RemoteControlService.isEnabled(ctx));
        o.put("accessibilityReady", RemoteControlService.isReady());
        o.put("width", capture.getWidth());
        o.put("height", capture.getHeight());
        o.put("deviceWidth", capture.getDeviceWidth());
        o.put("deviceHeight", capture.getDeviceHeight());
        o.put("seq", capture.getFrameSeq());
        o.put("lastFrameAtMs", capture.getLastFrameAtMs());
        o.put("fps", capture.getCaptureFps());
        o.put("targetFps", 30);
        String captureError = capture.getLastError();
        o.put("lastError", captureError == null ? "" : captureError);
        o.put("streamUrl", "/api/screen/stream");
        sendJson(out, 200, o);
    }

    private void serveScreenStream(OutputStream out, Map<String, String> headers, boolean headOnly)
            throws IOException {
        ScreenCaptureManager capture = ScreenCaptureManager.get(ctx);
        if (!capture.isRunning()) {
            JSONObject o = error("投屏未开启，请先在手机上开启网页投屏并授权录屏");
            try {
                o.put("screen_required", true);
                o.put("screen_running", false);
            } catch (Exception ignored) {
            }
            sendJson(out, 503, o);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastScreenStreamEventAt > 5000) {
            lastScreenStreamEventAt = now;
            emit("电脑打开了网页投屏");
        }

        String boundary = "KizunaFrame";
        writeStreamHeaders(out, 200, "multipart/x-mixed-replace; boundary=" + boundary, -1,
                "Cache-Control: no-store, no-cache, must-revalidate\r\n"
                        + "Pragma: no-cache\r\nExpires: 0\r\n");
        if (headOnly) {
            return;
        }

        int lastSeq = -1;
        while (running && capture.isRunning()) {
            ScreenCaptureManager.Frame frame = capture.getFrame(lastSeq, 1000);
            if (frame == null) {
                continue;
            }
            if (frame.seq == lastSeq) {
                continue;
            }
            lastSeq = frame.seq;
            try {
                StringBuilder part = new StringBuilder();
                part.append("--").append(boundary).append("\r\n");
                part.append("Content-Type: image/jpeg\r\n");
                part.append("Content-Length: ").append(frame.jpeg.length).append("\r\n\r\n");
                out.write(part.toString().getBytes(StandardCharsets.UTF_8));
                out.write(frame.jpeg);
                out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                // 浏览器关闭页面/切换页面时连接会被客户端主动断开
                return;
            }
        }
        try {
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException ignored) {
        }
    }

    private void handleScreenControl(OutputStream out, InputStream body) throws Exception {
        if (!RemoteControlService.isReady()) {
            JSONObject o = error("请先在手机上开启无障碍服务（Kizuna 远程控制）");
            o.put("accessibility_required", true);
            o.put("accessibilityEnabled", RemoteControlService.isEnabled(ctx));
            sendJson(out, 403, o);
            return;
        }
        JSONObject payload = readJsonObject(body);
        if (payload == null) {
            sendJson(out, 400, error("请求内容无效"));
            return;
        }
        String type = payload.optString("type", "");
        boolean accepted;
        String label;
        if ("tap".equals(type)) {
            if (!validUnit(payload, "x") || !validUnit(payload, "y")) {
                sendJson(out, 400, error("点击坐标无效"));
                return;
            }
            accepted = RemoteControlService.tap(
                    (float) payload.optDouble("x", 0),
                    (float) payload.optDouble("y", 0));
            label = "点击";
        } else if ("swipe".equals(type)) {
            if (!validUnit(payload, "x1") || !validUnit(payload, "y1")
                    || !validUnit(payload, "x2") || !validUnit(payload, "y2")) {
                sendJson(out, 400, error("滑动坐标无效"));
                return;
            }
            double duration = payload.optDouble("duration", 300);
            if (Double.isNaN(duration) || Double.isInfinite(duration)) {
                duration = 300;
            }
            int ms = (int) Math.max(80, Math.min(2000, duration));
            accepted = RemoteControlService.swipe(
                    (float) payload.optDouble("x1", 0),
                    (float) payload.optDouble("y1", 0),
                    (float) payload.optDouble("x2", 0),
                    (float) payload.optDouble("y2", 0), ms);
            label = "滑动";
        } else if ("back".equals(type) || "home".equals(type) || "recents".equals(type)
                || "notifications".equals(type) || "lock".equals(type)) {
            accepted = RemoteControlService.performAction(type);
            label = "back".equals(type) ? "返回"
                    : "home".equals(type) ? "回到主页"
                    : "recents".equals(type) ? "打开最近任务"
                    : "notifications".equals(type) ? "打开通知栏" : "锁定屏幕";
        } else if ("text".equals(type)) {
            String text = payload.optString("text", "");
            if (text.length() > 2000) {
                sendJson(out, 400, error("输入文字过长（最多 2000 个字符）"));
                return;
            }
            accepted = RemoteControlService.inputText(text);
            label = "输入文字";
        } else {
            sendJson(out, 400, error("不支持的控制类型"));
            return;
        }

        if (!accepted) {
            sendJson(out, 403, error("无障碍服务尚未连接，请在手机设置中重新开启"));
            return;
        }
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("type", type);
        sendJson(out, 200, res);

        long now = System.currentTimeMillis();
        if (now - lastScreenEventAt > 2500) {
            lastScreenEventAt = now;
            emit("电脑正在远程控制手机（" + label + "）");
        }
    }

    private static boolean validUnit(JSONObject obj, String key) {
        double value = obj.optDouble(key, Double.NaN);
        return !Double.isNaN(value) && !Double.isInfinite(value) && value >= 0 && value <= 1;
    }

    private void handlePairApi(Map<String, String> headers, InputStream body, OutputStream out,
                               String remoteIp) throws Exception {
        String cid = cookieValue(headers, PairingManager.COOKIE_CLIENT);
        if (!PairingManager.isValidClientId(cid)) {
            JSONObject err = error("配对会话已失效，请刷新配对页面");
            err.put("attemptsRemaining", 0);
            err.put("need_refresh", true);
            sendJson(out, 401, err);
            return;
        }
        String text;
        try {
            text = readText(body, 4096);
        } catch (IOException e) {
            sendJson(out, 413, error("请求内容过大"));
            return;
        }
        String code;
        try {
            JSONObject json = new JSONObject(text);
            code = json.optString("code", "");
        } catch (Exception e) {
            JSONObject err = error("请输入 6 位数字配对码");
            err.put("attemptsRemaining", 0);
            err.put("need_refresh", false);
            sendJson(out, 400, err);
            return;
        }
        PairingManager.VerifyResult result = pairing.verify(cid, code, remoteIp,
                headers.get("user-agent"));
        if (!result.ok) {
            JSONObject err = error(result.error);
            err.put("attemptsRemaining", result.attemptsRemaining);
            err.put("need_refresh", result.needRefresh);
            sendJson(out, 401, err);
            return;
        }
        JSONObject ok = new JSONObject();
        ok.put("ok", true);
        ok.put("paired", true);
        sendJson(out, 200, ok, cookieHeader(PairingManager.COOKIE_AUTH, result.token));
        emit("电脑配对成功" + (remoteIp == null || remoteIp.isEmpty() ? "" : "（" + remoteIp + "）"));
    }

    private void handleDelete(OutputStream out, long id) throws IOException {
        JSONObject r = PhotoStore.delete(ctx, id);
        if (r.optBoolean("ok")) {
            emit("电脑删除了 1 张照片");
        }
        sendJson(out, 200, r);
    }

    private static String normalizeKind(String raw) {
        if (raw == null) {
            return null;
        }
        String k = raw.trim().toLowerCase(Locale.ROOT);
        if ("image".equals(k) || "photo".equals(k) || "images".equals(k) || "photos".equals(k)) {
            return "image";
        }
        if ("video".equals(k) || "videos".equals(k)) {
            return "video";
        }
        if ("audio".equals(k) || "audios".equals(k)) {
            return "audio";
        }
        return null;
    }

    private static String kindNoun(String kind) {
        if ("video".equals(kind)) {
            return "视频";
        }
        if ("audio".equals(kind)) {
            return "音频";
        }
        return "图片";
    }

    private static String kindUnit(String kind) {
        if ("video".equals(kind)) {
            return "个视频";
        }
        if ("audio".equals(kind)) {
            return "个音频";
        }
        return "张图片";
    }

    private static void decorateImage(JSONObject o) {
        try {
            long id = o.optLong("id", 0);
            o.put("kind", "image");
            o.put("key", "image:" + id);
            if (!o.has("title")) {
                o.put("title", o.optString("name"));
            }
            if (!o.has("artist")) o.put("artist", "");
            if (!o.has("album")) o.put("album", "");
            if (!o.has("duration")) o.put("duration", 0);
            o.put("url", "/api/media/image/" + id);
            o.put("downloadUrl", "/api/media-download/image/" + id);
        } catch (Exception ignored) {
        }
    }

    private JSONObject listMedia(String kind, int offset, int limit, String sort,
                                 long from, long to) throws Exception {
        if (!"image".equals(kind)) {
            return MediaLibrary.list(ctx, kind, offset, limit, sort, from, to);
        }
        JSONObject res = PhotoStore.listPhotos(ctx, offset, limit, sort, from, to);
        JSONArray items = res.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o != null) {
                    decorateImage(o);
                }
            }
        }
        return res;
    }

    private void handleDeleteMedia(OutputStream out, String kind, long id) throws IOException {
        JSONObject r = deleteOne(kind, id);
        if (r.optBoolean("ok")) {
            emit("电脑删除了 1 个" + kindNoun(kind));
        }
        sendJson(out, 200, r);
    }

    private JSONObject deleteOne(String kind, long id) {
        JSONObject r = "image".equals(kind)
                ? PhotoStore.delete(ctx, id)
                : MediaLibrary.delete(ctx, kind, id);
        try {
            if (!r.has("kind")) r.put("kind", kind);
            if (!r.has("id")) r.put("id", id);
            if ("image".equals(kind)) {
                r.put("key", "image:" + id);
            }
        } catch (Exception ignored) {
        }
        return r;
    }

    private JSONObject serveMediaMeta(String kind, long id) {
        JSONObject meta;
        if ("image".equals(kind)) {
            meta = PhotoStore.meta(ctx, id);
            if (meta != null) {
                try {
                    meta.put("kind", "image");
                    meta.put("key", "image:" + id);
                } catch (Exception ignored) {
                }
            }
            return meta;
        }
        return MediaLibrary.meta(ctx, kind, id);
    }

    private void serveMedia(OutputStream out, String kind, long id, boolean attachment,
                            Map<String, String> headers, boolean headOnly) throws IOException {
        JSONObject meta = serveMediaMeta(kind, id);
        if (meta == null) {
            sendJson(out, 404, error(kindNoun(kind) + "不存在"));
            return;
        }
        String noun = kindNoun(kind);
        String name = meta.optString("name", "file");
        String mime = meta.optString("mime", "application/octet-stream");
        long total = meta.optLong("size", 0);
        if (total <= 0) {
            sendJson(out, 404, error(noun + "内容不可读"));
            return;
        }

        String rangeHeader = headers.get("range");
        long start = 0;
        long end = total - 1;
        int code = 200;
        if (rangeHeader != null) {
            long[] range = parseRange(rangeHeader, total);
            if (range == null) {
                writeStreamHeaders(out, 416, "application/json; charset=utf-8", 0,
                        "Content-Range: bytes */" + total + "\r\n");
                return;
            }
            start = range[0];
            end = range[1];
            code = 206;
        }
        long length = end - start + 1;

        StringBuilder extra = new StringBuilder();
        extra.append("Accept-Ranges: bytes\r\n");
        extra.append("Cache-Control: private, max-age=300\r\n");
        extra.append("Content-Disposition: ").append(contentDisposition(attachment, name)).append("\r\n");
        if (code == 206) {
            extra.append("Content-Range: bytes ").append(start).append('-').append(end)
                    .append('/').append(total).append("\r\n");
        }

        writeStreamHeaders(out, code, mime, length, extra.toString());
        if (headOnly) {
            return;
        }
        if ("image".equals(kind)) {
            PhotoStore.writeRange(ctx, id, start, length, out);
        } else {
            MediaLibrary.writeRange(ctx, kind, id, start, length, out);
        }
        if (attachment) {
            emit("电脑下载了 " + name);
        }
    }

    private void serveFile(OutputStream out, File file, boolean attachment,
                           Map<String, String> headers, boolean headOnly) throws IOException {
        long total = file.length();
        String name = file.getName();
        String mime = FileLibrary.mimeOf(name);
        String rangeHeader = headers.get("range");
        long start = 0;
        long end = total - 1;
        int code = 200;
        if (rangeHeader != null) {
            long[] range = total > 0 ? parseRange(rangeHeader, total) : null;
            if (range == null) {
                writeStreamHeaders(out, 416, "application/json; charset=utf-8", 0,
                        "Content-Range: bytes */" + total + "\r\n");
                return;
            }
            start = range[0];
            end = range[1];
            code = 206;
        }
        long length = end >= start ? end - start + 1 : 0;
        StringBuilder extra = new StringBuilder();
        extra.append("Accept-Ranges: bytes\r\n");
        extra.append("Cache-Control: private, max-age=300\r\n");
        extra.append("Content-Disposition: ").append(contentDisposition(attachment, name))
                .append("\r\n");
        if (code == 206) {
            extra.append("Content-Range: bytes ").append(start).append('-').append(end)
                    .append('/').append(total).append("\r\n");
        }
        writeStreamHeaders(out, code, mime, length, extra.toString());
        if (headOnly || length == 0) {
            return;
        }
        RandomAccessFile input = new RandomAccessFile(file, "r");
        try {
            input.seek(start);
            byte[] buffer = new byte[64 * 1024];
            long remaining = length;
            while (remaining > 0) {
                int want = (int) Math.min(buffer.length, remaining);
                int read = input.read(buffer, 0, want);
                if (read < 0) {
                    break;
                }
                out.write(buffer, 0, read);
                remaining -= read;
            }
        } finally {
            input.close();
        }
        if (attachment) {
            emit("电脑下载了 " + name);
        }
    }

    private JSONObject readJsonObject(InputStream body) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = body.read(buf)) > 0) {
            total += n;
            if (total > MAX_JSON_BODY) {
                throw new IOException("请求体过大");
            }
            bos.write(buf, 0, n);
        }
        try {
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static List<Long> idsFromJson(JSONObject json, String key) {
        List<Long> ids = new ArrayList<Long>();
        if (json == null) {
            return ids;
        }
        JSONArray arr = json.optJSONArray(key);
        if (arr == null) {
            return ids;
        }
        for (int i = 0; i < arr.length(); i++) {
            long id = arr.optLong(i, 0);
            if (id > 0) {
                ids.add(id);
            }
        }
        return ids;
    }

    private void servePhoto(OutputStream out, long id, boolean attachment,
                            Map<String, String> headers, boolean headOnly) throws IOException {
        JSONObject meta = PhotoStore.meta(ctx, id);
        if (meta == null) {
            sendJson(out, 404, error("照片不存在"));
            return;
        }
        String name = meta.optString("name", "photo.jpg");
        String mime = meta.optString("mime", "application/octet-stream");
        long total = meta.optLong("size", 0);

        if (total <= 0) {
            sendJson(out, 404, error("照片内容不可读"));
            return;
        }

        String rangeHeader = headers.get("range");
        long start = 0;
        long end = total - 1;
        int code = 200;
        if (rangeHeader != null) {
            long[] range = parseRange(rangeHeader, total);
            if (range == null) {
                writeStreamHeaders(out, 416, "application/json; charset=utf-8", 0,
                        "Content-Range: bytes */" + total + "\r\n");
                return;
            }
            start = range[0];
            end = range[1];
            code = 206;
        }
        long length = end - start + 1;

        StringBuilder extra = new StringBuilder();
        extra.append("Accept-Ranges: bytes\r\n");
        extra.append("Cache-Control: private, max-age=300\r\n");
        extra.append("Content-Disposition: ").append(contentDisposition(attachment, name)).append("\r\n");
        if (code == 206) {
            extra.append("Content-Range: bytes ").append(start).append('-').append(end)
                    .append('/').append(total).append("\r\n");
        }

        writeStreamHeaders(out, code, mime, length, extra.toString());
        if (headOnly) {
            return;
        }
        PhotoStore.writeRange(ctx, id, start, length, out);
        if (attachment) {
            emit("电脑下载了 " + name);
        }
    }

    // ------------------------------------------------------------------ 响应输出

    private void sendJson(OutputStream out, int code, JSONObject obj) throws IOException {
        sendJson(out, code, obj, "");
    }

    private void sendJson(OutputStream out, int code, JSONObject obj, String extraHeaders) throws IOException {
        byte[] data = obj.toString().getBytes(StandardCharsets.UTF_8);
        sendBytes(out, code, "application/json; charset=utf-8", data,
                "Cache-Control: no-store\r\n" + (extraHeaders == null ? "" : extraHeaders), false);
    }

    private void sendRedirect(OutputStream out, String location, String extraHeaders) throws IOException {
        sendBytes(out, 302, "text/plain; charset=utf-8", new byte[0],
                "Location: " + location + "\r\nCache-Control: no-store\r\n"
                        + (extraHeaders == null ? "" : extraHeaders), false);
    }

    private void sendBytes(OutputStream out, int code, String contentType, byte[] data,
                           String extraHeaders, boolean headOnly) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n");
        sb.append("Content-Type: ").append(contentType).append("\r\n");
        sb.append("Content-Length: ").append(data.length).append("\r\n");
        sb.append("Connection: close\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");
        if (extraHeaders != null) {
            sb.append(extraHeaders);
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        if (!headOnly) {
            out.write(data);
        }
    }

    private void writeStreamHeaders(OutputStream out, int code, String contentType, long contentLength,
                                    String extraHeaders) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n");
        sb.append("Content-Type: ").append(contentType).append("\r\n");
        if (contentLength >= 0) {
            sb.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        sb.append("Connection: close\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");
        if (extraHeaders != null) {
            sb.append(extraHeaders);
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String statusText(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 302:
                return "Found";
            case 206:
                return "Partial Content";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 413:
                return "Payload Too Large";
            case 415:
                return "Unsupported Media Type";
            case 416:
                return "Range Not Satisfiable";
            case 429:
                return "Too Many Requests";
            case 500:
                return "Internal Server Error";
            case 503:
                return "Service Unavailable";
            default:
                return "OK";
        }
    }

    private static JSONObject error(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String contentDisposition(boolean attachment, String name) {
        String ascii = name.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "_");
        String encoded;
        try {
            encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            encoded = ascii;
        }
        return (attachment ? "attachment" : "inline")
                + "; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    private static String cookieHeader(String name, String value) {
        return "Set-Cookie: " + name + "=" + value + "; Max-Age=" + PairingManager.COOKIE_MAX_AGE
                + "; Path=/; HttpOnly; SameSite=Lax\r\n";
    }

    private static String cookieValue(Map<String, String> headers, String name) {
        String cookie = headers.get("cookie");
        if (cookie == null || cookie.isEmpty()) {
            return null;
        }
        String[] parts = cookie.split(";");
        for (String part : parts) {
            String item = part.trim();
            int eq = item.indexOf('=');
            if (eq > 0 && item.substring(0, eq).equals(name)) {
                return item.substring(eq + 1).trim();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 请求解析

    private byte[] indexHtml() throws IOException {
        if (indexHtml == null) {
            InputStream is = ctx.getAssets().open("web/index.html");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                PhotoStore.copyN(is, bos, -1);
                indexHtml = bos.toByteArray();
            } finally {
                try {
                    is.close();
                } catch (Exception ignored) {
                }
            }
        }
        return indexHtml;
    }

    private byte[] pairHtml() throws IOException {
        if (pairHtml == null) {
            InputStream is = ctx.getAssets().open("web/pair.html");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                PhotoStore.copyN(is, bos, -1);
                pairHtml = bos.toByteArray();
            } finally {
                try {
                    is.close();
                } catch (Exception ignored) {
                }
            }
        }
        return pairHtml;
    }

    private byte[] i18nJs() throws IOException {
        if (i18nJs == null) {
            InputStream is = ctx.getAssets().open("web/i18n.js");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                PhotoStore.copyN(is, bos, -1);
                i18nJs = bos.toByteArray();
            } finally {
                try {
                    is.close();
                } catch (Exception ignored) {
                }
            }
        }
        return i18nJs;
    }

    private String appLanguage() {
        return Localizer.normalize(ctx.getSharedPreferences("Kizuna", Context.MODE_PRIVATE)
                .getString("language", "zh-CN"));
    }

    private byte[] localizedHtml(byte[] raw) {
        String html = new String(raw, StandardCharsets.UTF_8)
                .replace("__KIZUNA_LANG__", appLanguage());
        return html.getBytes(StandardCharsets.UTF_8);
    }

    private static String readText(InputStream body, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int total = 0;
        int n;
        while ((n = body.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("请求内容过大");
            }
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private List<Long> readIds(InputStream body) throws IOException {
        List<Long> ids = new ArrayList<Long>();
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = body.read(buf)) > 0) {
                total += n;
                if (total > MAX_JSON_BODY) {
                    break;
                }
                bos.write(buf, 0, n);
            }
            JSONObject json = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            JSONArray arr = json.optJSONArray("ids");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    long id = arr.optLong(i, 0);
                    if (id > 0) {
                        ids.add(id);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ids;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                bos.write(c);
                if (bos.size() > MAX_HEADER_LINE) {
                    throw new IOException("请求头过长");
                }
            }
        }
        if (!any) {
            return null;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<String, String>();
        if (query == null || query.isEmpty()) {
            return map;
        }
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String k = idx >= 0 ? pair.substring(0, idx) : pair;
            String v = idx >= 0 ? pair.substring(idx + 1) : "";
            try {
                map.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    /**
     * 返回接口所需权限；多个权限用 | 分隔表示满足任意一个即可。
     * 网页、/api/info、/api/presence 不受单独权限限制。
     */
    private static String requiredScope(String path) {
        if (path == null || path.isEmpty()) return null;
        if (path.equals("/api/info") || path.equals("/api/presence")
                || path.equals("/api/health") || path.equals("/api/pair")) {
            return null;
        }
        if (path.startsWith("/api/files") || path.startsWith("/api/search")) {
            return PairingManager.SCOPE_FILES;
        }
        if (path.startsWith("/api/file") || path.startsWith("/api/file-download")
                || path.startsWith("/api/file-thumb")) {
            return PairingManager.SCOPE_FILES + "|" + PairingManager.SCOPE_CHAT;
        }
        if (path.startsWith("/api/chat")) {
            return PairingManager.SCOPE_CHAT;
        }
        if (path.startsWith("/api/screen")) {
            return PairingManager.SCOPE_SCREEN;
        }
        if (path.startsWith("/api/clipboard") || path.startsWith("/api/adb")) {
            return PairingManager.SCOPE_TOOLS;
        }
        if (path.startsWith("/api/photos") || path.startsWith("/api/thumb/")
                || path.startsWith("/api/photo/") || path.startsWith("/api/download/")
                || path.startsWith("/api/zip") || path.startsWith("/api/delete")
                || path.equals("/api/upload") || path.startsWith("/api/media")) {
            return PairingManager.SCOPE_MEDIA;
        }
        return null;
    }

    private static boolean hasAnyScope(PairingManager.Device device, String spec) {
        for (String scope : spec.split("\\|")) {
            if (device.has(scope)) {
                return true;
            }
        }
        return false;
    }

    private static long parseId(String raw) {
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static long parseLong(String raw, long def) {
        if (raw == null) {
            return def;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** 解析单段 Range 头，返回 {start, end}；无法满足时返回 null */
    private static long[] parseRange(String header, long total) {
        try {
            String r = header.trim();
            if (!r.startsWith("bytes=")) {
                return null;
            }
            r = r.substring(6).trim();
            int comma = r.indexOf(',');
            if (comma >= 0) {
                r = r.substring(0, comma).trim();
            }
            int dash = r.indexOf('-');
            if (dash < 0) {
                return null;
            }
            String a = r.substring(0, dash).trim();
            String b = r.substring(dash + 1).trim();
            long start;
            long end;
            if (a.isEmpty()) {
                long suffix = Long.parseLong(b);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0, total - suffix);
                end = total - 1;
            } else {
                start = Long.parseLong(a);
                end = b.isEmpty() ? total - 1 : Long.parseLong(b);
            }
            if (start < 0 || start >= total || end < start) {
                return null;
            }
            if (end >= total) {
                end = total - 1;
            }
            return new long[]{start, end};
        } catch (Exception e) {
            return null;
        }
    }

    /** 记录响应是否已经写出过数据，用于判断异常时还能不能补发 500 错误页 */
    private static final class TrackingOutputStream extends FilterOutputStream {
        volatile boolean written = false;

        TrackingOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            written = true;
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            written = true;
            out.write(b, off, len);
        }
    }

    /** 限定读取长度的输入流，避免把请求体之后的字节读进来 */
    private static final class LimitedInputStream extends InputStream {        private final InputStream in;
        private long remaining;

        LimitedInputStream(InputStream in, long length) {
            this.in = in;
            this.remaining = length;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int c = in.read();
            if (c >= 0) {
                remaining--;
            }
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }
    }
}
