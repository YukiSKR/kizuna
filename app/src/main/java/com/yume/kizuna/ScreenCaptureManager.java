package com.yume.kizuna;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 把手机屏幕持续抓成 JPEG 帧，供网页通过 multipart/x-mixed-replace 播放。
 * 只依赖系统 MediaProjection + ImageReader，不需要 root、ADB 或第三方库。
 */
public final class ScreenCaptureManager {

    public interface Listener {
        void onScreenStateChanged();
    }

    public static final class Frame {
        public final byte[] jpeg;
        public final int seq;
        public final int width;
        public final int height;

        Frame(byte[] jpeg, int seq, int width, int height) {
            this.jpeg = jpeg;
            this.seq = seq;
            this.width = width;
            this.height = height;
        }
    }

    private static final long FRAME_INTERVAL_MS = 24L;
    private static final int MAX_CAPTURE_WIDTH = 540;
    private static final int JPEG_QUALITY = 36;

    private static ScreenCaptureManager instance;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();
    private final Object frameLock = new Object();

    private volatile boolean running;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private int captureWidth;
    private int captureHeight;
    private int deviceWidth;
    private int deviceHeight;
    private byte[] latestJpeg;
    private int frameSeq;
    private long lastFrameAtMs;
    private volatile String lastError;
    private double captureFps;
    private long fpsWindowStart;
    private int fpsWindowFrames;

    private ScreenCaptureManager(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static ScreenCaptureManager get(Context context) {
        synchronized (ScreenCaptureManager.class) {
            if (instance == null) {
                instance = new ScreenCaptureManager(context);
            }
            return instance;
        }
    }

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyStateChanged() {
        for (final Listener listener : listeners) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onScreenStateChanged();
                }
            });
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int getWidth() {
        return captureWidth;
    }

    public int getHeight() {
        return captureHeight;
    }

    public int getDeviceWidth() {
        return deviceWidth;
    }

    public int getDeviceHeight() {
        return deviceHeight;
    }

    public int getFrameSeq() {
        synchronized (frameLock) {
            return frameSeq;
        }
    }

    public long getLastFrameAtMs() {
        return lastFrameAtMs;
    }

    public String getLastError() {
        return lastError;
    }

    public double getCaptureFps() {
        long now = SystemClock.uptimeMillis();
        synchronized (frameLock) {
            if (lastFrameAtMs == 0 || now - lastFrameAtMs > 2000) {
                return 0;
            }
            return Math.round(captureFps * 10) / 10.0;
        }
    }

    /**
     * 必须在 Service 已进入前台后调用；首次调用会弹系统录屏授权结果对应的 MediaProjection。
     * 如果从工作线程调用，会自动切到主线程执行。
     */
    public boolean startFromIntent(final int resultCode, final Intent data) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    startFromIntent(resultCode, data);
                }
            });
            return true;
        }
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            return false;
        }
        if (running) {
            return true;
        }
        stopInternal(false);

        MediaProjectionManager manager = (MediaProjectionManager)
                appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            return false;
        }
        MediaProjection mp = null;
        HandlerThread thread = null;
        ImageReader reader = null;
        VirtualDisplay display = null;
        try {
            mp = manager.getMediaProjection(resultCode, data);
            if (mp == null) {
                return false;
            }

            WindowManager wm = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(metrics);
            final int screenW = Math.max(1, metrics.widthPixels);
            final int screenH = Math.max(1, metrics.heightPixels);
            final int srcDensity = Math.max(1, metrics.densityDpi);

            final int width = Math.max(2, Math.min(screenW, MAX_CAPTURE_WIDTH) & ~1);
            int scaledH = (int) Math.round(screenH * (width / (double) screenW));
            final int height = Math.max(2, scaledH & ~1);
            final int density = Math.max(120, Math.round(srcDensity * (width / (float) screenW)));

            thread = new HandlerThread("Kizuna-screen-capture");
            thread.start();
            final Handler captureHandler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);

            final Bitmap[] paddedBitmap = new Bitmap[1];
            final Bitmap frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            final Canvas frameCanvas = new Canvas(frameBitmap);
            final ImageReader frameReader = reader;

            frameReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    if (!running) {
                        return;
                    }
                    Image image = null;
                    try {
                        image = r.acquireLatestImage();
                        if (image == null) {
                            return;
                        }
                        long now = SystemClock.uptimeMillis();
                        if (lastFrameAtMs != 0 && now - lastFrameAtMs < FRAME_INTERVAL_MS) {
                            return;
                        }
                        Image.Plane plane = image.getPlanes()[0];
                        ByteBuffer buffer = plane.getBuffer();
                        int pixelStride = plane.getPixelStride();
                        int rowStride = plane.getRowStride();
                        int rowPadding = rowStride - pixelStride * width;
                        int paddedWidth = width + rowPadding / Math.max(1, pixelStride);

                        buffer.rewind();
                        if (paddedWidth == width) {
                            // 部分机型 ImageReader 的行宽没有额外对齐填充，
                            // 此时必须按真实尺寸拷贝，不能用预分配的加宽 Bitmap（缓冲区会不足）。
                            frameBitmap.copyPixelsFromBuffer(buffer);
                        } else {
                            // copyPixelsFromBuffer 要求 Bitmap 尺寸与缓冲区严格匹配，
                            // 不能预分配一块更宽/更窄的复用位图。
                            Bitmap pad = paddedBitmap[0];
                            if (pad == null || pad.getWidth() != paddedWidth
                                    || pad.getHeight() != height) {
                                if (pad != null) {
                                    pad.recycle();
                                }
                                pad = Bitmap.createBitmap(paddedWidth, height,
                                        Bitmap.Config.ARGB_8888);
                                paddedBitmap[0] = pad;
                            }
                            pad.copyPixelsFromBuffer(buffer);
                            frameCanvas.drawBitmap(pad, 0, 0, null);
                        }

                        ByteArrayOutputStream out = new ByteArrayOutputStream(48 * 1024);
                        frameBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
                        lastFrameAtMs = now;
                        publishFrame(out.toByteArray());
                    } catch (Throwable t) {
                        // 个别机型在切换分辨率/锁屏瞬间会返回异常帧，丢弃该帧即可，但留下最后错误供状态接口排查
                        lastError = "frame " + t.getClass().getSimpleName() + ": " + t.getMessage();
                        Log.w("KizunaScreen", "frame capture failed", t);
                    } finally {
                        if (image != null) {
                            try {
                                image.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }, captureHandler);

            final MediaProjection projectionRef = mp;
            mp.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (ScreenCaptureManager.this) {
                                if (projection != projectionRef) {
                                    return;
                                }
                            }
                            stopInternal(false);
                        }
                    });
                }
            }, captureHandler);

            synchronized (this) {
                captureWidth = width;
                captureHeight = height;
                deviceWidth = screenW;
                deviceHeight = screenH;
                projection = mp;
                imageReader = reader;
                captureThread = thread;
                running = true;
                lastError = null;
                synchronized (frameLock) {
                    latestJpeg = null;
                    frameSeq = 0;
                    lastFrameAtMs = 0;
                    captureFps = 0;
                    fpsWindowStart = 0;
                    fpsWindowFrames = 0;
                }
            }

            display = mp.createVirtualDisplay("KizunaScreen", width, height, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, captureHandler);
            if (display == null) {
                stopInternal(true);
                return false;
            }
            virtualDisplay = display;
            notifyStateChanged();
            return true;
        } catch (Throwable t) {
            lastError = "start " + t.getClass().getSimpleName() + ": " + t.getMessage();
            try {
                if (display != null) {
                    display.release();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (reader != null) {
                    reader.close();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (thread != null) {
                    thread.quitSafely();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (mp != null) {
                    mp.stop();
                }
            } catch (Throwable ignored) {
            }
            synchronized (this) {
                projection = null;
                imageReader = null;
                captureThread = null;
                virtualDisplay = null;
                running = false;
            }
            notifyStateChanged();
            return false;
        }
    }

    private void publishFrame(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            return;
        }
        synchronized (frameLock) {
            latestJpeg = jpeg;
            frameSeq++;
            lastError = null;
            long now = SystemClock.uptimeMillis();
            if (fpsWindowStart == 0) {
                fpsWindowStart = now;
            }
            fpsWindowFrames++;
            long span = now - fpsWindowStart;
            if (span >= 500) {
                captureFps = fpsWindowFrames * 1000.0 / span;
                fpsWindowStart = now;
                fpsWindowFrames = 0;
            }
            frameLock.notifyAll();
        }
    }

    /**
     * 返回最新帧。若在 timeoutMs 内没有新帧，也会返回上一帧（可用于保活/检测写失败）。
     * 尚无任何帧时返回 null。
     */
    public Frame getFrame(int lastSeq, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + Math.max(0, timeoutMs);
        synchronized (frameLock) {
            while (running && latestJpeg != null && frameSeq == lastSeq) {
                long remaining = deadline - SystemClock.uptimeMillis();
                if (remaining <= 0) {
                    break;
                }
                try {
                    frameLock.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (latestJpeg == null) {
                return null;
            }
            return new Frame(latestJpeg, frameSeq, captureWidth, captureHeight);
        }
    }

    public void stop() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopInternal(true);
        } else {
            main.post(new Runnable() {
                @Override
                public void run() {
                    stopInternal(true);
                }
            });
        }
    }

    private synchronized void stopInternal(boolean stopProjection) {
        if (!running && projection == null && imageReader == null && virtualDisplay == null) {
            return;
        }
        running = false;
        VirtualDisplay display = virtualDisplay;
        ImageReader reader = imageReader;
        MediaProjection mp = projection;
        HandlerThread thread = captureThread;
        virtualDisplay = null;
        imageReader = null;
        projection = null;
        captureThread = null;
        synchronized (frameLock) {
            latestJpeg = null;
            frameSeq++;
            captureFps = 0;
            fpsWindowStart = 0;
            fpsWindowFrames = 0;
            frameLock.notifyAll();
        }
        try {
            if (display != null) {
                display.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (reader != null) {
                reader.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (thread != null) {
                thread.quitSafely();
            }
        } catch (Throwable ignored) {
        }
        if (stopProjection && mp != null) {
            try {
                mp.stop();
            } catch (Throwable ignored) {
            }
        }
        notifyStateChanged();
    }
}
