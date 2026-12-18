package com.yume.kizuna;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kizuna 的无障碍控制服务。
 * 只执行本机 HTTP 接口转发的 点击 / 滑动 / 全局动作 / 文字输入，
 * 不读取界面文本，也不上传任何界面内容。
 */
public class RemoteControlService extends AccessibilityService {

    public interface Listener {
        void onControlStateChanged();
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS =
            new CopyOnWriteArrayList<Listener>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile RemoteControlService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        notifyStateChanged();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不需要读取窗口内容事件；输入文字时按需查找当前焦点。
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) {
            instance = null;
        }
        notifyStateChanged();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        notifyStateChanged();
        super.onDestroy();
    }

    public static void addListener(Listener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyStateChanged() {
        for (final Listener listener : LISTENERS) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    listener.onControlStateChanged();
                }
            });
        }
    }

    public static boolean isReady() {
        return instance != null;
    }

    public static boolean isEnabled(Context context) {
        if (instance != null) {
            return true;
        }
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) {
                return false;
            }
            ComponentName component = new ComponentName(context, RemoteControlService.class);
            String full = component.flattenToString();
            String shortName = component.flattenToShortString();
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabled);
            while (splitter.hasNext()) {
                String item = splitter.next();
                if (item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static float[] screenSize() {
        RemoteControlService service = instance;
        if (service == null) {
            return null;
        }
        try {
            WindowManager wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(metrics);
            return new float[]{Math.max(1, metrics.widthPixels), Math.max(1, metrics.heightPixels)};
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 归一化坐标 0..1，映射到当前屏幕方向的实际像素。 */
    public static boolean tap(final float nx, final float ny) {
        final RemoteControlService service = instance;
        if (service == null) {
            return false;
        }
        final float[] size = screenSize();
        if (size == null) {
            return false;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Path path = new Path();
                    path.moveTo(clamp(nx) * size[0], clamp(ny) * size[1]);
                    GestureDescription.StrokeDescription stroke =
                            new GestureDescription.StrokeDescription(path, 0, 50);
                    service.dispatchGesture(new GestureDescription.Builder()
                            .addStroke(stroke).build(), null, null);
                } catch (Throwable ignored) {
                }
            }
        });
        return true;
    }

    public static boolean swipe(final float nx1, final float ny1, final float nx2,
                                final float ny2, final int durationMs) {
        final RemoteControlService service = instance;
        if (service == null) {
            return false;
        }
        final float[] size = screenSize();
        if (size == null) {
            return false;
        }
        final int duration = Math.max(80, Math.min(2000, durationMs));
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Path path = new Path();
                    path.moveTo(clamp(nx1) * size[0], clamp(ny1) * size[1]);
                    path.lineTo(clamp(nx2) * size[0], clamp(ny2) * size[1]);
                    GestureDescription.StrokeDescription stroke =
                            new GestureDescription.StrokeDescription(path, 0, duration);
                    service.dispatchGesture(new GestureDescription.Builder()
                            .addStroke(stroke).build(), null, null);
                } catch (Throwable ignored) {
                }
            }
        });
        return true;
    }

    public static boolean performAction(final String action) {
        final RemoteControlService service = instance;
        if (service == null || action == null) {
            return false;
        }
        final int globalAction;
        if ("back".equals(action)) {
            globalAction = AccessibilityService.GLOBAL_ACTION_BACK;
        } else if ("home".equals(action)) {
            globalAction = AccessibilityService.GLOBAL_ACTION_HOME;
        } else if ("recents".equals(action)) {
            globalAction = AccessibilityService.GLOBAL_ACTION_RECENTS;
        } else if ("notifications".equals(action)) {
            globalAction = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS;
        } else if ("lock".equals(action)) {
            if (Build.VERSION.SDK_INT < 28) {
                return false;
            }
            globalAction = AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN;
        } else {
            return false;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    service.performGlobalAction(globalAction);
                } catch (Throwable ignored) {
                }
            }
        });
        return true;
    }

    public static boolean inputText(final String text) {
        final RemoteControlService service = instance;
        if (service == null || text == null) {
            return false;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    AccessibilityNodeInfo root = service.getRootInActiveWindow();
                    if (root == null) {
                        return;
                    }
                    AccessibilityNodeInfo target = null;
                    try {
                        target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    } catch (Throwable ignored) {
                    }
                    if (target == null || !target.isEditable()) {
                        target = findEditable(root);
                    }
                    if (target == null) {
                        return;
                    }
                    Bundle args = new Bundle();
                    args.putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                    target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                } catch (Throwable ignored) {
                }
            }
        });
        return true;
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) {
            return null;
        }
        if (node.isEditable()) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            AccessibilityNodeInfo found = findEditable(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static float clamp(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, value));
    }
}
