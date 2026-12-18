package com.yume.kizuna;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * 通过 Shizuku 执行 shell 命令（ADB 权限）。
 *
 * 不再使用 LibADB 自己实现无线调试配对/连接：用户只需在手机上启动 Shizuku，
 * 允许 Kizuna 使用 Shizuku 后，就可以以 ADB shell（uid 2000）身份执行命令。
 */
public final class AdbBridge {
    private static final int REQUEST_CODE = 0x484B;
    private static final int COMMAND_TIMEOUT_MS = 20000;
    private static final int MAX_OUTPUT_BYTES = 512 * 1024;
    private static final int MAX_COMMAND_LENGTH = 4096;
    private static AdbBridge instance;

    private final Context app;
    private final Shizuku.OnRequestPermissionResultListener permissionListener;
    private volatile boolean permissionRequested;
    private volatile boolean lastGranted;
    private volatile String lastError = "";

    private AdbBridge(Context context) {
        app = context.getApplicationContext();
        lastGranted = checkPermissionQuietly();
        permissionListener = new Shizuku.OnRequestPermissionResultListener() {
            @Override
            public void onRequestPermissionResult(int requestCode, int grantResult) {
                if (requestCode == REQUEST_CODE) {
                    permissionRequested = false;
                    lastGranted = grantResult == PackageManager.PERMISSION_GRANTED;
                    if (!lastGranted) {
                        lastError = "Shizuku 权限未授予";
                    }
                }
            }
        };
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable t) {
            lastError = messageOf(t);
        }
    }

    public static synchronized AdbBridge get(Context context) {
        if (instance == null) {
            instance = new AdbBridge(context);
        }
        return instance;
    }

    private static String messageOf(Throwable t) {
        String msg = t.getMessage();
        return msg == null || msg.isEmpty() ? t.getClass().getSimpleName() : msg;
    }

    private boolean checkPermissionQuietly() {
        try {
            if (!Shizuku.pingBinder()) {
                return false;
            }
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            lastError = messageOf(t);
            return false;
        }
    }

    public boolean serviceRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            lastError = messageOf(t);
            return false;
        }
    }

    public boolean hasPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                return false;
            }
            boolean ok = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            lastGranted = ok;
            return ok;
        } catch (Throwable t) {
            lastError = messageOf(t);
            return false;
        }
    }

    public boolean connected() {
        return serviceRunning() && hasPermission();
    }

    /** 申请 Shizuku 权限；结果通过 Shizuku 的权限回调异步返回，前端轮询状态即可。 */
    public synchronized void requestPermission() throws IOException {
        if (!serviceRunning()) {
            throw new IOException("Shizuku 服务未运行，请先安装并启动 Shizuku");
        }
        if (hasPermission()) {
            return;
        }
        try {
            permissionRequested = true;
            lastError = "";
            Shizuku.requestPermission(REQUEST_CODE);
        } catch (Throwable t) {
            permissionRequested = false;
            throw new IOException("无法申请 Shizuku 权限：" + messageOf(t));
        }
    }

    public synchronized JSONObject status() throws Exception {
        JSONObject o = new JSONObject();
        boolean running = serviceRunning();
        boolean granted = running && hasPermission();
        o.put("ok", true);
        o.put("available", running);
        o.put("connected", granted);
        o.put("granted", granted);
        o.put("running", running);
        o.put("permissionRequested", permissionRequested);
        o.put("mode", "shizuku");
        o.put("device", Build.MODEL);
        o.put("android", Build.VERSION.RELEASE);
        int uid = -1;
        int version = -1;
        if (running) {
            try {
                uid = Shizuku.getUid();
            } catch (Throwable ignored) {
            }
            try {
                version = Shizuku.getVersion();
            } catch (Throwable ignored) {
            }
        }
        o.put("uid", granted ? uid : -1);
        o.put("shizukuVersion", version);
        o.put("message", running
                ? (granted ? "Shizuku 已授权，可执行 ADB Shell 命令" : "请在手机上允许 Kizuna 使用 Shizuku")
                : "Shizuku 服务未运行，请先启动 Shizuku");
        o.put("lastError", lastError == null ? "" : lastError);
        return o;
    }

    private static Thread drain(final ParcelFileDescriptor descriptor,
                                final ByteArrayOutputStream sink,
                                final Throwable[] failure) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
                    byte[] buffer = new byte[8192];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (sink.size() + n > MAX_OUTPUT_BYTES) {
                            throw new IOException("命令输出过长（最多 512 KB）");
                        }
                        sink.write(buffer, 0, n);
                    }
                } catch (Throwable t) {
                    synchronized (failure) {
                        if (failure[0] == null) {
                            failure[0] = t;
                        }
                    }
                }
            }
        }, "Kizuna-shizuku-io");
        thread.setDaemon(true);
        return thread;
    }

    /** 使用 Shizuku 的 IShizukuService.newProcess 执行 shell 命令并返回 stdout/stderr。 */
    public synchronized JSONObject execute(String command) throws Exception {
        if (command == null) {
            throw new IllegalArgumentException("命令不能为空");
        }
        final String cmd = command.trim();
        if (cmd.isEmpty()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        if (cmd.length() > MAX_COMMAND_LENGTH) {
            throw new IllegalArgumentException("命令过长（最多 4096 个字符）");
        }
        if (cmd.indexOf('\n') >= 0 || cmd.indexOf('\r') >= 0 || cmd.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("命令中不能包含换行或空字符");
        }
        if (!serviceRunning()) {
            throw new IOException("Shizuku 服务未运行，请先启动 Shizuku");
        }
        if (!hasPermission()) {
            throw new IOException("尚未授予 Shizuku 权限，请先点击「申请权限」");
        }

        IBinder binder = Shizuku.getBinder();
        if (binder == null) {
            throw new IOException("Shizuku 服务不可用");
        }
        IShizukuService service = IShizukuService.Stub.asInterface(binder);
        IRemoteProcess process = service.newProcess(
                new String[]{"sh", "-c", cmd}, null, null);
        if (process == null) {
            throw new IOException("创建 Shizuku Shell 进程失败");
        }

        final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        final Throwable[] ioFailure = new Throwable[1];
        Thread outThread = drain(process.getInputStream(), stdout, ioFailure);
        Thread errThread = drain(process.getErrorStream(), stderr, ioFailure);
        outThread.start();
        errThread.start();

        boolean finished;
        try {
            finished = process.waitForTimeout(COMMAND_TIMEOUT_MS, "MILLISECONDS");
        } catch (Throwable t) {
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
            throw new IOException("执行 Shizuku 命令失败：" + messageOf(t));
        }
        if (!finished) {
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
            throw new IOException("命令执行超时（" + (COMMAND_TIMEOUT_MS / 1000) + " 秒）");
        }
        outThread.join(2000);
        errThread.join(2000);
        Throwable failure;
        synchronized (ioFailure) {
            failure = ioFailure[0];
        }
        if (failure != null) {
            throw new IOException(messageOf(failure));
        }

        int exitCode = process.exitValue();
        String out = stdout.toString("UTF-8");
        String err = stderr.toString("UTF-8");
        String combined = out;
        if (!err.isEmpty()) {
            if (!combined.isEmpty() && !combined.endsWith("\n")) {
                combined += "\n";
            }
            combined += err;
        }
        JSONObject result = new JSONObject();
        result.put("ok", true);
        result.put("output", combined);
        result.put("stdout", out);
        result.put("stderr", err);
        result.put("exitCode", exitCode);
        result.put("command", cmd);
        result.put("connected", true);
        result.put("mode", "shizuku");
        try {
            result.put("uid", Shizuku.getUid());
        } catch (Throwable ignored) {
        }
        return result;
    }
}
