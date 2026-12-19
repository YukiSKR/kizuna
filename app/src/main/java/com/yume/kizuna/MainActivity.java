package com.yume.kizuna;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.projection.MediaProjectionManager;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 主界面：展示服务状态、访问地址、照片数量与最近动态。
 * 界面全部用代码构建，不依赖 XML 布局与任何第三方库。
 */
public class MainActivity extends Activity implements ServerManager.Listener {

    private static final int REQ_PERMISSIONS = 100;
    private static final int REQ_SCREEN = 101;
    private static final int REQ_CHAT_FILE = 102;
    private static final String PREFS = "Kizuna";
    private static final String KEY_GUIDE_SEEN = "guide_seen";
    private static final String KEY_DARK_THEME = "dark_theme";
    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_REOPEN_SETTINGS = "reopen_settings";

    private static final String PERM_READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES";
    private static final String PERM_READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO";
    private static final String PERM_READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO";
    private static final String PERM_READ_MEDIA_VISUAL_USER_SELECTED =
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED";
    private static final String PERM_POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";

    private int COLOR_BG = 0xFFF4F6FB;
    private int COLOR_CARD = 0xFFFFFFFF;
    private int COLOR_TEXT = 0xFF16213E;
    private int COLOR_MUTED = 0xFF7A869A;
    private int COLOR_ACCENT = 0xFF2F6BFF;
    private int COLOR_ACCENT_SOFT = 0xFFEAF1FF;
    private int COLOR_SUCCESS = 0xFF16A36A;
    private int COLOR_DANGER = 0xFFE5484D;
    private int COLOR_BORDER = 0xFFDCE3F0;
    private int COLOR_DARK_BTN = 0xFF16213E;
    private int COLOR_HINT = 0xFFA7B1C2;
    private int COLOR_INPUT = 0xFFF7F9FD;
    private int COLOR_BODY = 0xFF4A5670;
    private int COLOR_WARN_BG = 0xFFFFF6E3;
    private int COLOR_WARN_TITLE = 0xFF8A5300;
    private int COLOR_WARN_TEXT = 0xFF7A6230;
    private int COLOR_OFFLINE = 0xFFC3CBD9;
    private int COLOR_DIVIDER = 0xFFD6DEEC;
    private boolean darkTheme = false;
    private String appLanguage = "zh-CN";

    private TextView statusText;
    private TextView portText;
    private TextView urlText;
    private TextView urlHint;
    private TextView primaryBtn;
    private TextView copyBtn;
    private TextView photoCountText;
    private TextView modelText;
    private TextView portStatText;
    private TextView logText;
    private View statusDot;
    private View permissionCard;
    private TextView screenStatusText;
    private TextView screenBtn;
    private TextView accessBtn;
    private View homePage;
    private View chatPage;
    private View settingsPage;
    private View preferencesPage;
    private boolean preferencesOpen = false;
    private FrameLayout contentContainer;
    private View bottomNav;
    private ScrollView chatScroll;
    private LinearLayout chatMessagesBox;
    private EditText chatInput;
    private TextView chatSendBtn;
    private TextView chatAttachBtn;
    private TextView chatSyncText;
    private TextView chatRefreshBtn;
    private LinearLayout homeTab;
    private LinearLayout chatTab;
    private LinearLayout settingsTab;
    private ImageView homeTabIcon;
    private TextView homeTabLabel;
    private ImageView chatTabIcon;
    private TextView chatTabLabel;
    private ImageView settingsTabIcon;
    private TextView settingsTabLabel;
    private LinearLayout deviceListBox;
    private TextView deviceCountText;
    private EditText portInput;
    private TextView settingsUrlText;
    private TextView qrEmptyText;
    private TextView savePortBtn;
    private ImageView qrImage;
    private int currentTab = 0;
    private boolean chatActivityVisible = false;
    private boolean chatLoading = false;
    private boolean chatSending = false;
    private boolean chatRefreshPending = false;
    private String chatSignature = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService thumbExecutor = Executors.newFixedThreadPool(2);
    private final Runnable chatPoll = new Runnable() {
        @Override
        public void run() {
            if (!chatActivityVisible || currentTab != 1) {
                return;
            }
            refreshChat(false);
            handler.postDelayed(this, 1500);
        }
    };
    private final Runnable clipboardPoll = new Runnable() {
        @Override
        public void run() {
            ClipboardBridge.capture(MainActivity.this);
            handler.postDelayed(this, 1500);
        }
    };
    private final Runnable devicePoll = new Runnable() {
        @Override
        public void run() {
            if (!chatActivityVisible || currentTab != 2) {
                return;
            }
            refreshDeviceList();
            handler.postDelayed(this, 5000);
        }
    };
    private final List<String> logs = new ArrayList<String>();
    private boolean pendingStart = false;
    private ScreenCaptureManager screenCapture;
    private PairingManager pairing;
    private Dialog pairDialog;
    private String pairDialogClientId;
    private String dismissedPairKey;

    private final PairingManager.Listener pairingListener = new PairingManager.Listener() {
        @Override
        public void onPairRequested(PairingManager.PendingRequest request) {
            showPairDialog(request);
        }

        @Override
        public void onPairResolved(String clientId) {
            if (pairDialogClientId != null && pairDialogClientId.equals(clientId)) {
                dismissPairDialog();
            }
            if (dismissedPairKey != null && dismissedPairKey.startsWith(clientId + ":")) {
                dismissedPairKey = null;
            }
            if (currentTab == 2) {
                refreshDeviceList();
            }
        }
    };

    private final ScreenCaptureManager.Listener screenListener = new ScreenCaptureManager.Listener() {
        @Override
        public void onScreenStateChanged() {
            refreshControlUi();
        }
    };

    private final RemoteControlService.Listener controlListener = new RemoteControlService.Listener() {
        @Override
        public void onControlStateChanged() {
            refreshControlUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences appPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        darkTheme = appPrefs.getBoolean(KEY_DARK_THEME, false);
        appLanguage = Localizer.normalize(appPrefs.getString(KEY_LANGUAGE, "zh-CN"));
        applyThemePalette();
        pairing = PairingManager.get(this);
        screenCapture = ScreenCaptureManager.get(this);
        screenCapture.addListener(screenListener);
        RemoteControlService.addListener(controlListener);
        getWindow().setStatusBarColor(COLOR_BG);
        getWindow().setNavigationBarColor(COLOR_BG);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        if (darkTheme) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        } else {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);

        setContentView(buildContentView());
        ServerManager.addListener(this);
        renderLogs();
        refreshUi();
        refreshPermissionCard();
        loadStats();
        refreshControlUi();
        showGuideIfNeeded();
        if (appPrefs.getBoolean(KEY_REOPEN_SETTINGS, false)) {
            appPrefs.edit().putBoolean(KEY_REOPEN_SETTINGS, false).apply();
            openPreferencesPage(false);
        }
        handleShareIntent(getIntent());
    }

    private void applyThemePalette() {
        if (darkTheme) {
            COLOR_BG = 0xFF0F141C;
            COLOR_CARD = 0xFF181F2B;
            COLOR_TEXT = 0xFFF1F4FA;
            COLOR_MUTED = 0xFF94A0B4;
            COLOR_ACCENT = 0xFF6C96FF;
            COLOR_ACCENT_SOFT = 0xFF1D2A44;
            COLOR_SUCCESS = 0xFF58D39B;
            COLOR_DANGER = 0xFFFF7B7F;
            COLOR_BORDER = 0xFF2B3444;
            COLOR_DARK_BTN = 0xFF243352;
            COLOR_HINT = 0xFF667085;
            COLOR_INPUT = 0xFF141B26;
            COLOR_BODY = 0xFFB7C2D6;
            COLOR_WARN_BG = 0xFF2B2415;
            COLOR_WARN_TITLE = 0xFFF6C56B;
            COLOR_WARN_TEXT = 0xFFD7BC7D;
            COLOR_OFFLINE = 0xFF4B576A;
            COLOR_DIVIDER = 0xFF2B3444;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        chatActivityVisible = true;
        handler.removeCallbacks(clipboardPoll);
        handler.post(clipboardPoll);
        pairing.addListener(pairingListener);
        refreshUi();
        refreshPermissionCard();
        loadStats();
        refreshControlUi();
        showPendingPairing();
        if (currentTab == 1) {
            refreshChat(false);
            scheduleChatPoll();
        } else if (currentTab == 2) {
            refreshSettingsPage();
            refreshDeviceList();
            handler.removeCallbacks(devicePoll);
            handler.postDelayed(devicePoll, 5000);
        }
    }

    @Override
    protected void onPause() {
        chatActivityVisible = false;
        handler.removeCallbacks(chatPoll);
        handler.removeCallbacks(clipboardPoll);
        handler.removeCallbacks(devicePoll);
        pairing.removeListener(pairingListener);
        if (screenCapture != null) {
            screenCapture.removeListener(screenListener);
        }
        RemoteControlService.removeListener(controlListener);
        dismissPairDialog();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        pairing.removeListener(pairingListener);
        dismissPairDialog();
        ServerManager.removeListener(this);
        thumbExecutor.shutdownNow();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    // ------------------------------------------------------------------ 界面构建

    private View buildContentView() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(COLOR_BG);

        FrameLayout content = new FrameLayout(this);
        contentContainer = content;
        shell.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        homePage = buildHomeScroll();
        content.addView(homePage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        chatPage = buildChatPage();
        chatPage.setVisibility(View.GONE);
        content.addView(chatPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        settingsPage = buildSettingsPage();
        settingsPage.setVisibility(View.GONE);
        content.addView(settingsPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bottomNav = buildBottomNav();
        shell.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return shell;
    }

    private View buildHomeScroll() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(28));
        scroll.addView(root);

        root.addView(buildHeader());
        root.addView(buildStatusCard());
        root.addView(buildControlCard());
        root.addView(buildPermissionCard());
        root.addView(buildStatsCard());
        root.addView(buildStepsCard());
        root.addView(buildLogCard());
        return scroll;
    }

    private View buildBottomNav() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(6), dp(12), dp(6));
        bar.setBackgroundColor(COLOR_CARD);
        bar.setElevation(dp(8));

        chatTab = buildTab(R.drawable.ic_tab_chat, L("聊天", "Chat"), 1);
        homeTab = buildTab(R.drawable.ic_tab_home, L("主页", "Home"), 0);
        settingsTab = buildTab(R.drawable.ic_settings_sliders, L("服务", "Service"), 2);
        homeTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTab(0);
            }
        });
        chatTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTab(1);
            }
        });
        settingsTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTab(2);
            }
        });
        bar.addView(chatTab, new LinearLayout.LayoutParams(0, dp(56), 1f));
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(0, dp(56), 1f);
        htp.leftMargin = dp(8);
        bar.addView(homeTab, htp);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(0, dp(56), 1f);
        stp.leftMargin = dp(8);
        bar.addView(settingsTab, stp);
        updateBottomNav();
        return bar;
    }

    private LinearLayout buildTab(int iconRes, String labelText, int kind) {
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(dp(8), dp(4), dp(8), dp(4));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(COLOR_MUTED);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        tab.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView label = text(labelText, 11.5f, COLOR_MUTED, false);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(1);
        tab.addView(label, llp);

        if (kind == 0) {
            homeTabIcon = icon;
            homeTabLabel = label;
        } else if (kind == 1) {
            chatTabIcon = icon;
            chatTabLabel = label;
        } else {
            settingsTabIcon = icon;
            settingsTabLabel = label;
        }
        return tab;
    }

    private View buildChatPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(COLOR_BG);
        page.setPadding(0, dp(14), 0, 0);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(2), dp(18), dp(10));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("本机聊天", 22, COLOR_TEXT, true);
        titleBlock.addView(title);
        chatSyncText = text("正在读取聊天记录…", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stp.topMargin = dp(3);
        titleBlock.addView(chatSyncText, stp);
        header.addView(titleBlock, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chatRefreshBtn = text("刷新", 12.5f, COLOR_ACCENT, true);
        chatRefreshBtn.setGravity(Gravity.CENTER);
        chatRefreshBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        chatRefreshBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x222F6BFF),
                roundRect(COLOR_ACCENT_SOFT, 12), null));
        chatRefreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshChat(true);
            }
        });
        header.addView(chatRefreshBtn);
        page.addView(header);

        chatScroll = new ScrollView(this);
        chatScroll.setFillViewport(true);
        chatScroll.setClipToPadding(false);
        chatMessagesBox = new LinearLayout(this);
        chatMessagesBox.setOrientation(LinearLayout.VERTICAL);
        chatMessagesBox.setPadding(dp(16), dp(8), dp(16), dp(12));
        chatScroll.addView(chatMessagesBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(14), dp(10), dp(14), dp(14));
        composer.setBackgroundColor(COLOR_CARD);
        composer.setElevation(dp(6));

        chatAttachBtn = text("附件", 13, COLOR_ACCENT, true);
        chatAttachBtn.setGravity(Gravity.CENTER);
        GradientDrawable attachBg = roundRect(COLOR_CARD, 14);
        attachBg.setStroke(dp(1), COLOR_BORDER);
        chatAttachBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x222F6BFF),
                attachBg, null));
        chatAttachBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickChatAttachment();
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(54), dp(46));
        alp.rightMargin = dp(8);
        composer.addView(chatAttachBtn, alp);

        chatInput = new EditText(this);
        chatInput.setHint(tr("输入消息，发给电脑…"));
        chatInput.setHintTextColor(COLOR_HINT);
        chatInput.setTextColor(COLOR_TEXT);
        chatInput.setTextSize(14.5f);
        chatInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        chatInput.setMaxLines(4);
        chatInput.setMinHeight(dp(46));
        chatInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable inputBg = roundRect(COLOR_INPUT, 14);
        inputBg.setStroke(dp(1), COLOR_BORDER);
        chatInput.setBackground(inputBg);
        composer.addView(chatInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chatSendBtn = text("发送", 14, 0xFFFFFFFF, true);
        chatSendBtn.setGravity(Gravity.CENTER);
        chatSendBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 14), null));
        chatSendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendChatMessage();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(64), dp(46));
        blp.leftMargin = dp(8);
        composer.addView(chatSendBtn, blp);
        page.addView(composer);
        return page;
    }

    private View buildSettingsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(COLOR_BG);
        page.setPadding(0, dp(14), 0, 0);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(2), dp(18), dp(10));
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        headerText.addView(text("服务", 22, COLOR_TEXT, true));
        TextView subtitle = text("共享服务与已配对设备", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(3);
        headerText.addView(subtitle, slp);
        header.addView(headerText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView prefsBtn = new ImageView(this);
        prefsBtn.setImageResource(R.drawable.ic_tab_settings);
        prefsBtn.setColorFilter(COLOR_TEXT);
        prefsBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        prefsBtn.setPadding(dp(11), dp(11), dp(11), dp(11));
        prefsBtn.setContentDescription("设置");
        prefsBtn.setTooltipText("设置");
        prefsBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),
                roundRect(COLOR_CARD, 16), null));
        prefsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPreferencesPage();
            }
        });
        header.addView(prefsBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));
        page.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), 0, dp(18), dp(28));
        scroll.addView(root);

        LinearLayout portCard = card();
        portCard.addView(text("服务端口", 18, COLOR_TEXT, true));
        TextView portDesc = text("保存后会自动重启共享服务，默认端口为 8088。", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams pdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pdLp.topMargin = dp(4);
        portCard.addView(portDesc, pdLp);

        LinearLayout portRow = new LinearLayout(this);
        portRow.setOrientation(LinearLayout.HORIZONTAL);
        portRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(12);

        portInput = new EditText(this);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setSingleLine(true);
        portInput.setHint("1024 - 65535");
        portInput.setText(String.valueOf(ServerManager.getPreferredPort(this)));
        portInput.setTextSize(15);
        portInput.setTextColor(COLOR_TEXT);
        portInput.setHintTextColor(COLOR_HINT);
        portInput.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable inputBg = roundRect(COLOR_INPUT, 12);
        inputBg.setStroke(dp(1), COLOR_BORDER);
        portInput.setBackground(inputBg);
        portRow.addView(portInput, new LinearLayout.LayoutParams(0, dp(46), 1f));

        savePortBtn = text("保存并重启", 14, 0xFFFFFFFF, true);
        savePortBtn.setGravity(Gravity.CENTER);
        savePortBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 14), null));
        savePortBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePortSetting();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(dp(108), dp(46));
        sbLp.leftMargin = dp(10);
        portRow.addView(savePortBtn, sbLp);
        portCard.addView(portRow, prLp);

        settingsUrlText = text("", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urlLp.topMargin = dp(10);
        portCard.addView(settingsUrlText, urlLp);
        root.addView(portCard);

        LinearLayout qrCard = card();
        qrCard.addView(text("扫码打开", 18, COLOR_TEXT, true));
        TextView qrDesc = text("手机和电脑连接同一个 Wi-Fi 后，扫描下方二维码即可访问。", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams qdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qdLp.topMargin = dp(4);
        qrCard.addView(qrDesc, qdLp);

        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams qbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qbLp.topMargin = dp(12);
        qrImage = new ImageView(this);
        qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrImage.setContentDescription("局域网访问地址二维码");
        qrBox.addView(qrImage, new LinearLayout.LayoutParams(dp(220), dp(220)));
        qrEmptyText = text("开启共享后自动生成二维码", 12, COLOR_MUTED, false);
        qrEmptyText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams qeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        qrBox.addView(qrEmptyText, qeLp);
        qrCard.addView(qrBox, qbLp);
        root.addView(qrCard);

        LinearLayout deviceCard = card();
        deviceCard.addView(text("已配对设备", 18, COLOR_TEXT, true));
        TextView deviceDesc = text("查看、命名并管理所有配对过的电脑；撤销后该设备需要重新配对。",
                12, COLOR_MUTED, false);
        LinearLayout.LayoutParams ddLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ddLp.topMargin = dp(4);
        deviceCard.addView(deviceDesc, ddLp);
        deviceCountText = text("", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dcLp.topMargin = dp(8);
        deviceCard.addView(deviceCountText, dcLp);
        deviceListBox = new LinearLayout(this);
        deviceListBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = dp(8);
        deviceCard.addView(deviceListBox, dlLp);
        root.addView(deviceCard);

        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        refreshSettingsPage();
        return page;
    }

    private void refreshDeviceList() {
        if (deviceListBox == null || pairing == null) {
            return;
        }
        final List<PairingManager.Device> devices = pairing.getDevices();
        int online = 0;
        for (PairingManager.Device d : devices) {
            if (PairingManager.isOnline(d)) online++;
        }
        if (deviceCountText != null) {
            deviceCountText.setText(devices.isEmpty()
                    ? L("还没有已配对设备", "No paired devices yet")
                    : L("共 " + devices.size() + " 台设备 · 在线 " + online + " 台",
                    devices.size() + " paired · " + online + " online"));
        }
        deviceListBox.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = text(L("电脑配对后会显示在这里。", "Paired computers will appear here."),
                    12.5f, COLOR_MUTED, false);
            empty.setPadding(dp(2), dp(8), dp(2), dp(8));
            deviceListBox.addView(empty);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        for (final PairingManager.Device d : devices) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable bg = roundRect(COLOR_INPUT, 14);
            bg.setStroke(dp(1), COLOR_BORDER);
            row.setBackground(bg);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(10);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(d.name, 15, COLOR_TEXT, true);
            top.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean isOnline = PairingManager.isOnline(d);
            TextView status = text(isOnline ? L("在线", "Online") : L("离线", "Offline"),
                    11.5f, isOnline ? COLOR_SUCCESS : COLOR_MUTED, false);
            status.setPadding(dp(9), dp(4), dp(9), dp(4));
            GradientDrawable sbg = roundRect(isOnline ? 0x1A16A36A : COLOR_INPUT, 10);
            sbg.setStroke(dp(1), isOnline ? COLOR_SUCCESS : COLOR_BORDER);
            status.setBackground(sbg);
            top.addView(status);
            row.addView(top);

            TextView meta = text(L("最后访问：", "Last seen: ")
                    + (d.lastSeenAt <= 0 ? L("从未", "never") : fmt.format(new Date(d.lastSeenAt)))
                    + (d.ip == null || d.ip.isEmpty() ? "" : "  ·  IP " + d.ip),
                    11.5f, COLOR_MUTED, false);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(4);
            row.addView(meta, mlp);

            HorizontalScrollView permissionScroll = new HorizontalScrollView(this);
            permissionScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout permissionRow = new LinearLayout(this);
            permissionRow.setOrientation(LinearLayout.HORIZONTAL);
            permissionRow.setPadding(0, dp(8), 0, dp(2));
            for (final String scope : PairingManager.SCOPES) {
                final boolean enabled = d.has(scope);
                TextView chip = text((enabled ? "✓ " : "○ ")
                                + PairingManager.permissionLabel(scope),
                        11.5f, enabled ? COLOR_ACCENT : COLOR_MUTED, false);
                chip.setPadding(dp(9), dp(5), dp(9), dp(5));
                GradientDrawable cbg = roundRect(enabled ? COLOR_ACCENT_SOFT : COLOR_INPUT, 10);
                cbg.setStroke(dp(1), enabled ? COLOR_ACCENT : COLOR_BORDER);
                chip.setBackground(cbg);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = dp(6);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pairing.setDevicePermission(d.id, scope, !enabled);
                        refreshDeviceList();
                    }
                });
                permissionRow.addView(chip, clp);
            }
            permissionScroll.addView(permissionRow);
            row.addView(permissionScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            TextView rename = text(L("重命名", "Rename"), 12, COLOR_ACCENT, true);
            rename.setPadding(dp(10), dp(7), dp(10), dp(7));
            rename.setBackground(new RippleDrawable(ColorStateList.valueOf(0x222F6BFF),
                    roundRect(COLOR_ACCENT_SOFT, 10), null));
            rename.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRenameDialog(d);
                }
            });
            actions.addView(rename);
            TextView revoke = text(L("远程注销", "Revoke"), 12, COLOR_DANGER, true);
            revoke.setPadding(dp(10), dp(7), dp(10), dp(7));
            revoke.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22E5484D),
                    roundRect(COLOR_CARD, 10), null));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = dp(8);
            revoke.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmRevokeDevice(d);
                }
            });
            actions.addView(revoke, vlp);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = dp(4);
            row.addView(actions, alp);
            deviceListBox.addView(row, rowLp);
        }
    }

    private void showRenameDialog(final PairingManager.Device device) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(device.name);
        input.setTextColor(COLOR_TEXT);
        input.setHintTextColor(COLOR_HINT);
        input.setSelection(input.getText().length());
        int pad = dp(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(6), pad, 0);
        wrap.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(L("重命名设备", "Rename device"))
                .setView(wrap)
                .setNegativeButton(L("取消", "Cancel"), null)
                .setPositiveButton(L("保存", "Save"), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (pairing.renameDevice(device.id, input.getText().toString())) {
                            refreshDeviceList();
                        } else {
                            Toast.makeText(MainActivity.this, L("名称不能为空", "Name cannot be empty"),
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private void confirmRevokeDevice(final PairingManager.Device device) {
        new AlertDialog.Builder(this)
                .setTitle(L("远程注销设备", "Revoke device"))
                .setMessage(L("确定撤销「" + device.name + "」的访问令牌吗？该设备下次访问需要重新输入配对码。",
                        "Revoke the access token for \"" + device.name
                                + "\"? It will need to pair again before accessing."))
                .setNegativeButton(L("取消", "Cancel"), null)
                .setPositiveButton(L("注销", "Revoke"), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        pairing.revokeDevice(device.id);
                        refreshDeviceList();
                        Toast.makeText(MainActivity.this, L("设备已注销", "Device revoked"),
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void openPreferencesPage() {
        openPreferencesPage(true);
    }

    private void openPreferencesPage(boolean animate) {
        if (preferencesOpen || contentContainer == null) {
            return;
        }
        preferencesOpen = true;
        preferencesPage = buildPreferencesContent();
        preferencesPage.setBackgroundColor(COLOR_BG);
        int width = contentContainer.getWidth();
        if (width <= 0) {
            width = getResources().getDisplayMetrics().widthPixels;
        }
        preferencesPage.setTranslationX(animate ? width : 0f);
        contentContainer.addView(preferencesPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (bottomNav != null) {
            bottomNav.setVisibility(View.GONE);
        }
        if (animate) {
            preferencesPage.animate()
                    .translationX(0f)
                    .setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
    }

    private void closePreferencesPage() {
        if (!preferencesOpen || preferencesPage == null) {
            return;
        }
        final View page = preferencesPage;
        preferencesOpen = false;
        preferencesPage = null;
        int width = contentContainer.getWidth();
        if (width <= 0) {
            width = getResources().getDisplayMetrics().widthPixels;
        }
        page.animate()
                .translationX(width)
                .setDuration(220)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        contentContainer.removeView(page);
                    }
                })
                .start();
        if (bottomNav != null) {
            bottomNav.setVisibility(View.VISIBLE);
        }
    }

    private void refreshPreferencesPage() {
        if (!preferencesOpen || preferencesPage == null) {
            return;
        }
        View old = preferencesPage;
        View fresh = buildPreferencesContent();
        fresh.setBackgroundColor(COLOR_BG);
        int index = contentContainer.indexOfChild(old);
        contentContainer.removeView(old);
        contentContainer.addView(fresh, index, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        preferencesPage = fresh;
    }

    @Override
    public void onBackPressed() {
        if (preferencesOpen) {
            closePreferencesPage();
            return;
        }
        super.onBackPressed();
    }

    private View buildPreferencesContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(28));
        scroll.addView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_arrow_back);
        back.setColorFilter(COLOR_TEXT);
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setPadding(dp(8), dp(8), dp(8), dp(8));
        back.setContentDescription(L("返回", "Back"));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),
                roundRect(COLOR_CARD, 12), null));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePreferencesPage();
            }
        });
        header.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_tab_settings);
        mark.setColorFilter(COLOR_ACCENT);
        mark.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams mkLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        mkLp.leftMargin = dp(10);
        header.addView(mark, mkLp);
        TextView title = text(L("设置", "Settings"), 22, COLOR_TEXT, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(8);
        header.addView(title, titleLp);
        root.addView(header);

        LinearLayout lookCard = card();
        lookCard.addView(text(L("外观与语言", "Appearance & language"), 16, COLOR_TEXT, true));
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        themeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(8);
        themeRow.addView(text(L("深色主题", "Dark theme"), 14, COLOR_TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch themeSwitch = new Switch(this);
        themeSwitch.setChecked(darkTheme);
        themeSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_DARK_THEME, isChecked)
                        .putBoolean(KEY_REOPEN_SETTINGS, true).apply();
                darkTheme = isChecked;
                recreate();
                overridePendingTransition(0, 0);
            }
        });
        themeRow.addView(themeSwitch);
        lookCard.addView(themeRow, trLp);

        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lrLp.topMargin = dp(10);
        langRow.addView(text(L("语言", "Language") + " · "
                        + Localizer.displayName(appLanguage),
                14, COLOR_TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView langBtn = text(L("切换", "Change"), 12, COLOR_ACCENT, true);
        langBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        langBtn.setBackground(roundRect(COLOR_ACCENT_SOFT, 10));
        langBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLanguagePicker();
            }
        });
        langRow.addView(langBtn);
        lookCard.addView(langRow, lrLp);
        root.addView(lookCard);

        LinearLayout versionCard = card();
        versionCard.addView(text(L("系统版本", "System version"), 13, COLOR_MUTED, false));
        versionCard.addView(text("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")",
                15, COLOR_TEXT, true));
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vLp.topMargin = dp(10);
        versionCard.addView(text(L("应用版本", "App version"), 13, COLOR_MUTED, false), vLp);
        versionCard.addView(text(appVersionText(), 15, COLOR_TEXT, true));
        root.addView(versionCard);

        LinearLayout logCard = card();
        logCard.addView(text(L("运行日志（可分享）", "Logs (shareable)"), 16, COLOR_TEXT, true));
        TextView logPreview = text(logPreviewText(), 11.5f, COLOR_BODY, false);
        logPreview.setTypeface(Typeface.MONOSPACE);
        logPreview.setMaxLines(8);
        logPreview.setPadding(dp(10), dp(8), dp(10), dp(8));
        logPreview.setBackground(roundRect(COLOR_INPUT, 10));
        LinearLayout.LayoutParams lpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpLp.topMargin = dp(10);
        logCard.addView(logPreview, lpLp);
        LinearLayout logActions = new LinearLayout(this);
        logActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView shareLog = smallButton(L("分享日志", "Share logs"), COLOR_ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareLogs();
            }
        });
        logActions.addView(shareLog);
        TextView clearLog = smallButton(L("清空日志", "Clear logs"), COLOR_MUTED, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppLog.clear(MainActivity.this);
                refreshPreferencesPage();
            }
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clLp.leftMargin = dp(8);
        logActions.addView(clearLog, clLp);
        LinearLayout.LayoutParams laLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        laLp.topMargin = dp(8);
        logCard.addView(logActions, laLp);
        root.addView(logCard);

        LinearLayout cacheCard = card();
        cacheCard.addView(text(L("本地缓存", "Local cache"), 16, COLOR_TEXT, true));
        TextView cacheSize = text(formatBytes(cacheBytes()), 13, COLOR_MUTED, false);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = dp(6);
        cacheCard.addView(cacheSize, csLp);
        TextView clearCache = smallButton(L("清除缓存", "Clear cache"), COLOR_ACCENT,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        clearCacheDirs();
                        refreshPreferencesPage();
                        Toast.makeText(MainActivity.this, L("缓存已清除", "Cache cleared"),
                                Toast.LENGTH_SHORT).show();
                    }
                });
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccLp.topMargin = dp(8);
        cacheCard.addView(clearCache, ccLp);
        root.addView(cacheCard);

        LinearLayout aboutCard = card();
        aboutCard.addView(text(L("关于项目", "About"), 16, COLOR_TEXT, true));
        TextView repo = linkText("https://github.com/YukiSKR/kizuna");
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rpLp.topMargin = dp(8);
        aboutCard.addView(repo, rpLp);
        TextView about = text(L("Kizuna 开源项目 · 局域网设备互联\nAGPL-3.0 License\nGitHub：https://github.com/YukiSKR",
                "Kizuna · local device interconnect\nAGPL-3.0 License\nGitHub: https://github.com/YukiSKR"),
                12, COLOR_MUTED, false);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = dp(6);
        aboutCard.addView(about, abLp);
        root.addView(aboutCard);
        return scroll;
    }

    /** 底部弹出的语言选择面板，四种语言用卡片/勾选态展示。 */
    private void showLanguagePicker() {
        final String[] codes = {"zh-CN", "zh-TW", "en", "ja"};
        final String[] nativeNames = {"简体中文", "繁體中文", "English", "日本語"};
        final AlertDialog dialog;
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(18), dp(18), dp(18), dp(24));
        sheet.setBackground(roundRect(COLOR_CARD, 26));
        dialog = new AlertDialog.Builder(this)
                .setView(sheet)
                .create();

        TextView title = text(L("选择语言", "Choose language"), 20, COLOR_TEXT, true);
        sheet.addView(title);
        TextView hint = text(L("选择后手机界面与网页端会同步切换", "The phone UI and web pages switch together"),
                12, COLOR_MUTED, false);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.topMargin = dp(4);
        hl.bottomMargin = dp(10);
        sheet.addView(hint, hl);

        for (int i = 0; i < codes.length; i++) {
            final String code = codes[i];
            boolean selected = code.equals(Localizer.normalize(appLanguage));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(13), dp(14), dp(13));
            row.setBackground(selected ? roundRect(COLOR_ACCENT_SOFT, 16) : roundRect(COLOR_INPUT, 16));

            TextView nativeName = text(nativeNames[i], 16, COLOR_TEXT, true);
            nativeName.setText(nativeNames[i]);
            row.addView(nativeName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView check = text(selected ? "✓" : "", 20, COLOR_ACCENT, true);
            check.setGravity(Gravity.CENTER);
            row.addView(check, new LinearLayout.LayoutParams(dp(28), dp(28)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dp(8);
            sheet.addView(row, rlp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (code.equals(Localizer.normalize(appLanguage))) {
                        dialog.dismiss();
                        return;
                    }
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_LANGUAGE, code)
                            .putBoolean(KEY_REOPEN_SETTINGS, true).apply();
                    appLanguage = code;
                    dialog.dismiss();
                    recreate();
                    overridePendingTransition(0, 0);
                }
            });
        }
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            window.setAttributes(lp);
            window.setDimAmount(0.45f);
        }
    }

    private TextView smallButton(String label, int color, View.OnClickListener listener) {
        TextView tv = text(label, 12.5f, color, true);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        tv.setBackground(new RippleDrawable(ColorStateList.valueOf(0x222F6BFF),
                roundRect(COLOR_CARD, 10), null));
        tv.setOnClickListener(listener);
        return tv;
    }

    private String appVersionText() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception e) {
            return "1.2";
        }
    }

    private String logPreviewText() {
        String log = AppLog.read(this);
        if (log == null || log.isEmpty()) {
            return L("暂无日志。服务事件会记录在这里。", "No logs yet. Service events will appear here.");
        }
        if (log.length() > 2400) {
            return "…\n" + log.substring(log.length() - 2400);
        }
        return log;
    }

    private void shareLogs() {
        String log = AppLog.read(this);
        if (log == null || log.isEmpty()) {
            log = "Kizuna 暂无运行日志";
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Kizuna 运行日志");
        send.putExtra(Intent.EXTRA_TEXT, log);
        try {
            startActivity(Intent.createChooser(send, L("分享 Kizuna 日志", "Share Kizuna logs")));
        } catch (Exception e) {
            Toast.makeText(this, L("没有可用的分享应用", "No share target available"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private long cacheBytes() {
        long total = dirSize(getCacheDir());
        try {
            File external = getExternalCacheDir();
            if (external != null) total += dirSize(external);
        } catch (Exception ignored) {
        }
        return total;
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        long total = 0L;
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        for (File f : files) {
            total += f.isDirectory() ? dirSize(f) : f.length();
        }
        return total;
    }

    private void clearCacheDirs() {
        deleteChildren(getCacheDir());
        try {
            File external = getExternalCacheDir();
            if (external != null) deleteChildren(external);
        } catch (Exception ignored) {
        }
    }

    private void deleteChildren(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                deleteChildren(f);
            }
            f.delete();
        }
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private String L(String zh, String en) {
        String lang = Localizer.normalize(appLanguage);
        if ("zh-CN".equals(lang)) return zh;
        if ("en".equals(lang)) return en;
        return Localizer.translate(this, zh, lang);
    }

    /** 直接翻译一段硬编码中文，供 setText/setHint 等非 text() 场景使用。 */
    private String tr(String zh) {
        return Localizer.translate(this, zh, appLanguage);
    }

    private TextView linkText(String value) {
        TextView tv = text(value, 13, COLOR_ACCENT, false);
        tv.setAutoLinkMask(Linkify.WEB_URLS);
        tv.setLinkTextColor(COLOR_ACCENT);
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        tv.setText(value);
        return tv;
    }

    private void savePortSetting() {
        String raw = portInput == null ? "" : portInput.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(raw);
        } catch (Exception e) {
            Toast.makeText(this, tr("请输入 1024-65535 之间的端口号"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (port < 1024 || port > 65535) {
            Toast.makeText(this, tr("端口号必须在 1024-65535 之间"), Toast.LENGTH_SHORT).show();
            return;
        }
        ServerManager.setPreferredPort(this, port);
        final boolean running = ServerManager.isRunning();
        if (running) {
            stopService(new Intent(this, PhotoServerService.class));
            ServerManager.stop();
            Toast.makeText(this, tr("端口已保存，正在重启服务…"), Toast.LENGTH_SHORT).show();
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startServer();
                    refreshSettingsPage();
                }
            }, 700);
        } else {
            Toast.makeText(this, tr("端口已保存，回到主页开启共享即可生效"), Toast.LENGTH_SHORT).show();
            refreshSettingsPage();
        }
    }

    private void refreshSettingsPage() {
        if (portInput != null && !portInput.hasFocus()) {
            portInput.setText(String.valueOf(ServerManager.getPreferredPort(this)));
        }
        boolean running = ServerManager.isRunning();
        String url = ServerManager.getUrl();
        String httpsUrl = ServerManager.getHttpsUrl();
        if (settingsUrlText != null) {
            if (running && url != null && !url.isEmpty()) {
                String addresses = tr("当前访问地址：") + url;
                if (httpsUrl != null && !httpsUrl.isEmpty()) {
                    addresses += "\n" + tr("HTTPS 地址：") + httpsUrl
                            + tr("（自签名证书，首次需手动信任）");
                }
                settingsUrlText.setText(addresses);
            } else {
                settingsUrlText.setText(tr("服务未开启：保存端口后回到主页点击开启共享"));
            }
        }
        if (qrImage == null || qrEmptyText == null) {
            return;
        }
        if (running && url != null && !url.isEmpty()) {
            try {
                qrImage.setImageBitmap(QrUtil.generate(url, dp(220)));
                qrImage.setVisibility(View.VISIBLE);
                qrEmptyText.setVisibility(View.GONE);
            } catch (Exception e) {
                qrImage.setVisibility(View.GONE);
                qrEmptyText.setText(tr("二维码生成失败：") + e.getMessage());
                qrEmptyText.setVisibility(View.VISIBLE);
            }
        } else {
            qrImage.setVisibility(View.GONE);
            qrEmptyText.setText(tr("开启共享后自动生成二维码"));
            qrEmptyText.setVisibility(View.VISIBLE);
        }
        refreshDeviceList();
    }

    private void showTab(int tab) {
        currentTab = tab;
        if (homePage != null) {
            homePage.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        }
        if (chatPage != null) {
            chatPage.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        }
        if (settingsPage != null) {
            settingsPage.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        }
        updateBottomNav();
        handler.removeCallbacks(chatPoll);
        handler.removeCallbacks(devicePoll);
        if (tab == 1) {
            refreshChat(false);
            scheduleChatPoll();
        } else if (tab == 2) {
            refreshSettingsPage();
            refreshDeviceList();
            handler.postDelayed(devicePoll, 5000);
        } else {
            refreshUi();
            loadStats();
        }
    }

    private void updateBottomNav() {
        if (homeTab == null || chatTab == null || settingsTab == null) {
            return;
        }
        styleTab(homeTab, homeTabIcon, homeTabLabel, currentTab == 0);
        styleTab(chatTab, chatTabIcon, chatTabLabel, currentTab == 1);
        styleTab(settingsTab, settingsTabIcon, settingsTabLabel, currentTab == 2);
    }

    private void styleTab(LinearLayout tab, ImageView icon, TextView label, boolean active) {
        tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x11000000),
                roundRect(active ? COLOR_ACCENT_SOFT : 0x00000000, 16), null));
        tab.setSelected(active);
        if (icon != null) {
            icon.setColorFilter(active ? COLOR_ACCENT : COLOR_MUTED);
        }
        if (label != null) {
            label.setTextColor(active ? COLOR_ACCENT : COLOR_MUTED);
            label.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void scheduleChatPoll() {
        handler.removeCallbacks(chatPoll);
        if (chatActivityVisible && currentTab == 1) {
            handler.postDelayed(chatPoll, 1500);
        }
    }

    private void refreshChat(boolean showToast) {
        if (chatLoading) {
            chatRefreshPending = true;
            return;
        }
        chatLoading = true;
        if (showToast && chatSyncText != null) {
            chatSyncText.setText(tr("正在刷新聊天记录…"));
        }
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONArray messages = null;
                String error = null;
                try {
                    JSONObject result = ChatStore.list(app);
                    messages = result.optJSONArray("messages");
                } catch (Exception e) {
                    error = e.getMessage() == null ? "读取失败" : e.getMessage();
                }
                final JSONArray loaded = messages;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        chatLoading = false;
                        if (loaded == null) {
                            if (chatSyncText != null) {
                                chatSyncText.setText(tr("聊天记录读取失败"));
                            }
                            if (showToast) {
                                Toast.makeText(MainActivity.this,
                                        "读取聊天失败：" + (failure == null ? "未知错误" : failure),
                                        Toast.LENGTH_LONG).show();
                            }
                        } else {
                            String signature = loaded.toString();
                            if (!signature.equals(chatSignature)) {
                                chatSignature = signature;
                                renderChat(loaded);
                            }
                            if (chatSyncText != null) {
                                chatSyncText.setText((ServerManager.isRunning()
                                        ? "电脑/手机实时同步 · "
                                        : "本机保存 · ") + loaded.length() + " 条");
                            }
                            if (showToast) {
                                Toast.makeText(MainActivity.this, tr("聊天记录已刷新"),
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                        if (chatRefreshPending) {
                            chatRefreshPending = false;
                            refreshChat(false);
                        }
                    }
                });
            }
        }).start();
    }

    private void renderChat(JSONArray messages) {
        if (chatMessagesBox == null || chatScroll == null) {
            return;
        }
        chatMessagesBox.removeAllViews();
        if (messages == null || messages.length() == 0) {
            TextView empty = text("还没有消息，发送第一条消息开始聊天。", 13, COLOR_MUTED, false);
            empty.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(80);
            chatMessagesBox.addView(empty, elp);
            return;
        }
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) {
                continue;
            }
            String id = m.optString("id", "");
            String sender = m.optString("sender", "");
            boolean welcome = "welcome".equals(id);
            boolean mine = "phone".equals(sender) && !welcome;
            String who = mine ? "我"
                    : ("computer".equals(sender) ? "电脑" : (welcome ? "Kizuna" : "手机"));
            String time = chatClock(m.optLong("timestamp", 0));
            String body = m.optString("text", "");
            JSONObject attachment = m.optJSONObject("attachment");

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(mine ? Gravity.END : Gravity.START);

            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setGravity(mine ? Gravity.END : Gravity.START);

            TextView head = text(who + (time.isEmpty() ? "" : "  " + time), 11, COLOR_MUTED, false);
            head.setGravity(mine ? Gravity.END : Gravity.START);
            block.addView(head);

            LinearLayout bubble = new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable bubbleBg = roundRect(mine ? COLOR_ACCENT : COLOR_CARD, 16);
            if (!mine) {
                bubbleBg.setStroke(dp(1), COLOR_BORDER);
                bubble.setElevation(dp(1));
            }
            bubble.setBackground(bubbleBg);

            if (!body.isEmpty()) {
                TextView bodyView = text(body, 14.5f, mine ? 0xFFFFFFFF : COLOR_TEXT, false);
                bodyView.setTextIsSelectable(true);
                bodyView.setLineSpacing(dp(2), 1f);
                bodyView.setMaxWidth(dp(238));
                bubble.addView(bodyView);
            }

            if (attachment != null) {
                if (!body.isEmpty()) {
                    View spacer = new View(this);
                    bubble.addView(spacer, new LinearLayout.LayoutParams(1, dp(6)));
                }
                String name = attachment.optString("name", "附件");
                long size = attachment.optLong("size", 0);
                String storedPath = attachment.optString("path", "");
                final String path = storedPath.isEmpty()
                        ? resolveChatAttachmentPath(name, attachment.optString("category", ""))
                        : storedPath;
                View attachmentView = buildChatAttachmentView(name, size, path, mine);
                bubble.addView(attachmentView);
            }

            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(4);
            block.addView(bubble, blp);

            row.addView(block, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(9);
            chatMessagesBox.addView(row, rlp);
        }
        chatScroll.post(new Runnable() {
            @Override
            public void run() {
                chatScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private String chatClock(long timestamp) {
        if (timestamp <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    private View buildChatAttachmentView(String name, long size, final String path, boolean mine) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean video = isVideoName(lower);
        boolean image = !video && isImageName(lower);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this,
                        path.isEmpty() ? "附件保存在 /sdcard/download/Kizuna"
                                : "附件保存在：" + path,
                        Toast.LENGTH_LONG).show();
            }
        });

        if (image || video) {
            final FrameLayout preview = new FrameLayout(this);
            preview.setBackground(roundRect(0xFF0B1220, 12));
            final ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setVisibility(View.INVISIBLE);
            preview.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            final TextView placeholder = text(video ? "🎬 视频" : "🖼 图片",
                    13, 0xFFB8C4DA, false);
            placeholder.setGravity(Gravity.CENTER);
            preview.addView(placeholder, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (video) {
                TextView play = text("▶", 20, 0xFFFFFFFF, true);
                play.setGravity(Gravity.CENTER);
                play.setBackground(roundRect(0x99000000, 22));
                FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(44), dp(44));
                plp.gravity = Gravity.CENTER;
                preview.addView(play, plp);
            }

            LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(dp(220), dp(150));
            wrap.addView(preview, previewLp);
            if (!path.isEmpty()) {
                loadChatThumbnail(path, thumb, placeholder);
            } else {
                        placeholder.setText(tr("未找到附件"));
            }

            TextView meta = text((video ? "🎬 " : "🖼 ") + name + "\n" + formatChatSize(size),
                    11.5f, mine ? 0xFFFFFFFF : COLOR_TEXT, false);
            meta.setPadding(dp(2), dp(6), dp(2), 0);
            meta.setMaxWidth(dp(220));
            wrap.addView(meta);
            return wrap;
        }

        TextView fileView = text(chatAttachmentGlyph(lower) + "  " + name + "\n" + formatChatSize(size),
                12.5f, mine ? 0xFFFFFFFF : COLOR_ACCENT, false);
        fileView.setPadding(dp(10), dp(7), dp(10), dp(7));
        fileView.setMaxWidth(dp(238));
        fileView.setBackground(roundRect(mine ? 0x33FFFFFF : COLOR_ACCENT_SOFT, 10));
        fileView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this,
                        path.isEmpty() ? "附件保存在 /sdcard/download/Kizuna"
                                : "附件保存在：" + path,
                        Toast.LENGTH_LONG).show();
            }
        });
        wrap.addView(fileView);
        return wrap;
    }

    private void loadChatThumbnail(final String path, final ImageView target, final View placeholder) {
        final int wanted = dp(240);
        final Context app = getApplicationContext();
        thumbExecutor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = null;
                try {
                    byte[] bytes = FileLibrary.thumbnail(app, path, wanted);
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                } catch (Exception ignored) {
                    bitmap = null;
                }
                final Bitmap result = bitmap;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (result != null) {
                            target.setImageBitmap(result);
                            target.setVisibility(View.VISIBLE);
                            placeholder.setVisibility(View.GONE);
                        } else if (placeholder instanceof TextView) {
                            ((TextView) placeholder).setText(tr("预览不可用"));
                        }
                    }
                });
            }
        });
    }

    /** 兼容只保存文件名的旧聊天记录，在默认附件目录中找回文件。 */
    private String resolveChatAttachmentPath(String name, String category) {
        if (name == null || name.trim().isEmpty()) {
            return "";
        }
        File root = new File(Environment.getExternalStorageDirectory(), "download/Kizuna");
        String folder = category == null || category.trim().isEmpty()
                ? FileLibrary.uploadCategory(name) : category;
        File direct = new File(new File(root, folder), name);
        if (direct.isFile()) {
            return direct.getAbsolutePath();
        }
        File[] files = new File(root, folder).listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && name.equals(file.getName())) {
                    return file.getAbsolutePath();
                }
            }
        }
        return "";
    }

    private boolean isImageName(String lower) {
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp")
                || lower.endsWith(".heic") || lower.endsWith(".heif");
    }

    private boolean isVideoName(String lower) {
        return lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".webm")
                || lower.endsWith(".mov") || lower.endsWith(".mkv") || lower.endsWith(".3gp")
                || lower.endsWith(".ts") || lower.endsWith(".avi");
    }

    private String chatAttachmentGlyph(String lower) {
        if (lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z")
                || lower.endsWith(".tar") || lower.endsWith(".gz")) {
            return "🗜";
        }
        if (lower.endsWith(".apk")) {
            return "📦";
        }
        if (lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx")
                || lower.endsWith(".txt") || lower.endsWith(".xls") || lower.endsWith(".xlsx")
                || lower.endsWith(".ppt") || lower.endsWith(".pptx")) {
            return "📄";
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".flac")
                || lower.endsWith(".aac") || lower.endsWith(".ogg") || lower.endsWith(".m4a")) {
            return "♫";
        }
        return "📁";
    }

    private String formatChatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void setChatBusy(boolean busy, String status) {
        chatSending = busy;
        if (chatSendBtn != null) {
            chatSendBtn.setEnabled(!busy);
            chatSendBtn.setAlpha(busy ? 0.55f : 1f);
        }
        if (chatAttachBtn != null) {
            chatAttachBtn.setEnabled(!busy);
            chatAttachBtn.setAlpha(busy ? 0.55f : 1f);
        }
        if (busy && status != null && chatSyncText != null) {
            chatSyncText.setText(status);
        }
    }

    private void sendChatMessage() {
        if (chatSending || chatInput == null) {
            return;
        }
        final String text = chatInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, tr("请输入消息"), Toast.LENGTH_SHORT).show();
            return;
        }
        setChatBusy(true, "发送中…");
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    ChatStore.addFromPhone(app, text, null);
                } catch (Exception e) {
                    error = e.getMessage() == null ? "发送失败" : e.getMessage();
                }
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setChatBusy(false, null);
                        if (failure != null) {
                            Toast.makeText(MainActivity.this, tr("发送失败：") + failure,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (chatInput != null) {
                            chatInput.setText("");
                        }
                        refreshChat(false);
                    }
                });
            }
        }).start();
    }

    private void pickChatAttachment() {
        if (chatSending) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_CHAT_FILE);
        } catch (Exception e) {
            Toast.makeText(this, tr("无法打开文件选择器：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void uploadChatAttachment(final Uri uri) {
        if (chatSending || uri == null) {
            return;
        }
        final String text = chatInput == null ? "" : chatInput.getText().toString().trim();
        setChatBusy(true, "上传附件中…");
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    String name = queryDisplayName(app, uri);
                    JSONObject saved = saveChatUri(app, uri, name);
                    JSONObject attachment = new JSONObject();
                    attachment.put("path", saved.optString("path", ""));
                    attachment.put("name", saved.optString("name", name));
                    attachment.put("size", saved.optLong("size", 0));
                    ChatStore.addFromPhone(app, text, attachment);
                } catch (Exception e) {
                    error = e.getMessage() == null ? "附件发送失败" : e.getMessage();
                }
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setChatBusy(false, null);
                        if (failure != null) {
                            Toast.makeText(MainActivity.this, tr("发送附件失败：") + failure,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (chatInput != null) {
                            chatInput.setText("");
                        }
                        refreshChat(false);
                    }
                });
            }
        }).start();
    }

    private String queryDisplayName(Context app, Uri uri) {
        String name = uri.getLastPathSegment();
        Cursor cursor = null;
        try {
            cursor = app.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0 && !cursor.isNull(index)) {
                    String candidate = cursor.getString(index);
                    if (candidate != null && !candidate.trim().isEmpty()) {
                        name = candidate;
                    }
                }
            }
        } catch (Exception ignored) {
            // 使用 URI 最后一段作为文件名
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        if (name == null) {
            name = "chat_file";
        }
        name = new File(name).getName();
        return name.trim().isEmpty() ? "chat_file" : name;
    }

    private JSONObject saveChatUri(Context app, Uri uri, String name) throws Exception {
        ContentResolver resolver = app.getContentResolver();
        long size = -1;
        Cursor cursor = null;
        try {
            cursor = resolver.query(uri, new String[]{OpenableColumns.SIZE},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) {
                    size = cursor.getLong(index);
                }
            }
        } catch (Exception ignored) {
            // 无法读取大小时走缓存复制
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        if (size > FileLibrary.MAX_UPLOAD_BYTES) {
            throw new Exception("文件不能超过 300 MB");
        }
        if (size > 0) {
            InputStream input = resolver.openInputStream(uri);
            if (input == null) {
                throw new Exception("无法读取所选文件");
            }
            try {
                return FileLibrary.saveUploadAuto(app, name, input, size);
            } finally {
                input.close();
            }
        }
        File temp = new File(app.getCacheDir(), "Kizuna-chat-upload.tmp");
        long total = 0;
        InputStream input = null;
        OutputStream output = null;
        try {
            input = resolver.openInputStream(uri);
            if (input == null) {
                throw new Exception("无法读取所选文件");
            }
            output = new FileOutputStream(temp);
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                total += n;
                if (total > FileLibrary.MAX_UPLOAD_BYTES) {
                    throw new Exception("文件不能超过 300 MB");
                }
                output.write(buffer, 0, n);
            }
            output.flush();
        } finally {
            if (input != null) {
                input.close();
            }
            if (output != null) {
                output.close();
            }
        }
        if (total <= 0) {
            temp.delete();
            throw new Exception("文件内容为空");
        }
        FileInputStream stream = new FileInputStream(temp);
        try {
            return FileLibrary.saveUploadAuto(app, name, stream, total);
        } finally {
            stream.close();
            temp.delete();
        }
    }

    private View buildControlCard() {
        LinearLayout card = card();
        card.addView(text("网页投屏与远程控制", 15, COLOR_TEXT, true));

        TextView desc = text(
                "开启投屏后，电脑网页可以查看手机屏幕；开启无障碍控制后，还可以在网页上点击、滑动、返回和输入文字。",
                12.5f, COLOR_BODY, false);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(8);
        card.addView(desc, dlp);

        screenStatusText = text("投屏未开启", 13, COLOR_MUTED, true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12);
        card.addView(screenStatusText, slp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        card.addView(row, rlp);

        screenBtn = new TextView(this);
        screenBtn.setText(tr("开启投屏"));
        screenBtn.setTextSize(14);
        screenBtn.setTypeface(Typeface.DEFAULT_BOLD);
        screenBtn.setGravity(Gravity.CENTER);
        screenBtn.setTextColor(0xFFFFFFFF);
        screenBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 12), null));
        screenBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onScreenClick();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        row.addView(screenBtn, blp);

        accessBtn = new TextView(this);
        accessBtn.setText(tr("无障碍控制：去开启"));
        accessBtn.setTextSize(13);
        accessBtn.setTypeface(Typeface.DEFAULT_BOLD);
        accessBtn.setGravity(Gravity.CENTER);
        accessBtn.setTextColor(COLOR_ACCENT);
        accessBtn.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable accessBg = roundRect(COLOR_CARD, 12);
        accessBg.setStroke(dp(1), COLOR_BORDER);
        accessBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), accessBg, null));
        accessBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAccessClick();
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        alp.leftMargin = dp(10);
        row.addView(accessBtn, alp);

        TextView hint = text(
                "首次开启投屏时系统会弹出录屏授权；无障碍服务需要在系统设置中手动开启。两者都只在本机运行，通过配对后的局域网连接使用。",
                12, COLOR_MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(10);
        card.addView(hint, hlp);
        return card;
    }

    /** Android 11+ 删除其他应用创建的照片需要「所有文件访问权限」，这里给出引导入口 */
    private View buildPermissionCard() {
        LinearLayout card = card();
        card.setBackground(roundRect(COLOR_WARN_BG, 20));

        TextView title = text("允许删除手机里的媒体（可选）", 15, COLOR_WARN_TITLE, true);
        card.addView(title);

        TextView desc = text(
                "Android 11 及以上系统规定：删除其他应用保存的媒体，需要授予「所有文件访问权限」。开启后即可在电脑网页上直接删除任意图片、视频或音频；不开启也能正常浏览、下载和上传。",
                12.5f, COLOR_WARN_TEXT, false);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(8);
        card.addView(desc, dlp);

        TextView btn = new TextView(this);
        btn.setText(tr("去开启「所有文件访问权限」"));
        btn.setTextSize(14);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 12), null));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAllFilesAccessSettings();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        blp.topMargin = dp(12);
        card.addView(btn, blp);

        permissionCard = card;
        return card;
    }

    private boolean isAllFilesGranted() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    private void refreshPermissionCard() {
        if (permissionCard != null) {
            permissionCard.setVisibility(isAllFilesGranted() ? View.GONE : View.VISIBLE);
        }
    }

    private void openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < 30) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception e2) {
                Toast.makeText(this,
                        "无法打开系统设置，请到 设置 → 应用 → 特殊应用权限 → 所有文件访问权限 中手动开启",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ------------------------------------------------------------------ 首次启动引导

    private static final int[] GUIDE_ICONS = {
            R.drawable.ic_guide_wifi,
            R.drawable.ic_guide_share,
            R.drawable.ic_guide_photo,
            R.drawable.ic_guide_lock
    };
    private static final String[] GUIDE_TITLES = {
            "连接同一个网络",
            "一键开启共享",
            "电脑浏览器打开",
            "下载与管理媒体"
    };
    private static final String[] GUIDE_DESCS = {
            "手机和电脑连接同一个 Wi-Fi，或者让电脑连接手机热点，确保两边处于同一局域网。",
            "在主界面点「开启共享」，允许访问图片、视频和音频。Kizuna 会在手机上启动一个本地服务。",
            "在电脑浏览器输入主界面显示的 http 地址。首次打开时手机会弹出 6 位配对码，在电脑上输入即可，配对成功后长期有效。",
            "网页中可单张下载和播放，也可点左上角小圆点多选；删除其他应用创建的媒体需先开启「所有文件访问权限」。"
    };

    // ------------------------------------------------------------------ 电脑配对

    private void showPendingPairing() {
        if (pairing == null || isFinishing()) {
            return;
        }
        PairingManager.PendingRequest pending = pairing.getLatestPending();
        if (pending != null && !pairKey(pending).equals(dismissedPairKey)) {
            showPairDialog(pending);
        }
    }

    private static String pairKey(PairingManager.PendingRequest request) {
        return request.clientId + ":" + request.code;
    }

    private void showPairDialog(final PairingManager.PendingRequest request) {
        if (request == null || isFinishing()) {
            return;
        }
        if (pairKey(request).equals(dismissedPairKey)) {
            return;
        }
        if (pairDialog != null && pairDialog.isShowing()) {
            if (request.clientId.equals(pairDialogClientId)) {
                return;
            }
            dismissPairDialog();
        }

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COLOR_CARD, 24));
        card.setPadding(dp(24), dp(28), dp(24), dp(18));

        TextView title = text("电脑请求配对", 20, COLOR_TEXT, true);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        String from = request.ip == null || request.ip.isEmpty() ? "局域网中的电脑" : request.ip;
        TextView sub = text("来自 " + from, 13, COLOR_MUTED, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slip = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slip.topMargin = dp(8);
        card.addView(sub, slip);

        TextView code = text(request.code, 38, COLOR_ACCENT, true);
        code.setGravity(Gravity.CENTER);
        code.setLetterSpacing(0.18f);
        code.setPadding(dp(12), dp(18), dp(12), dp(18));
        code.setBackground(roundRect(COLOR_ACCENT_SOFT, 18));
        code.setTextIsSelectable(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(20);
        card.addView(code, clp);

        TextView desc = text("请在电脑上的配对页面输入这个 6 位配对码。配对码 5 分钟内有效，配对成功后这台电脑无需再次输入。",
                13, COLOR_BODY, false);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(14);
        card.addView(desc, dlp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        alp.topMargin = dp(20);
        card.addView(actions, alp);

        final TextView close = text("关闭", 14, COLOR_MUTED, false);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(12), 0, dp(12), 0);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissedPairKey = pairKey(request);
                dialog.dismiss();
            }
        });
        actions.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View spacer = new View(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        final TextView copy = text("复制配对码", 14, 0xFFFFFFFF, true);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(18), 0, dp(18), 0);
        copy.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 12), null));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Kizuna 配对码", request.code));
                    Toast.makeText(MainActivity.this, tr("配对码已复制"), Toast.LENGTH_SHORT).show();
                }
            }
        });
        actions.addView(copy, new LinearLayout.LayoutParams(dp(132), ViewGroup.LayoutParams.MATCH_PARENT));

        dialog.setContentView(card);
        dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(android.content.DialogInterface d) {
                dismissedPairKey = pairKey(request);
            }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (pairDialog == dialog) {
                    pairDialog = null;
                    pairDialogClientId = null;
                }
            }
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setLayout(dp(328), ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
        pairDialog = dialog;
        pairDialogClientId = request.clientId;
        dialog.show();
    }

    private void dismissPairDialog() {
        Dialog d = pairDialog;
        pairDialog = null;
        pairDialogClientId = null;
        if (d != null) {
            try {
                if (d.isShowing()) {
                    d.dismiss();
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 首次安装打开时自动展示；长按顶部图标可以再次查看 */
    private void showGuideIfNeeded() {
        if (isFinishing()) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_GUIDE_SEEN, false)) {
            return;
        }
        showGuideDialog();
    }

    private void showGuideDialog() {
        if (isFinishing()) {
            return;
        }
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COLOR_CARD, 24));
        card.setPadding(dp(24), dp(30), dp(24), dp(20));

        final FrameLayout pages = new FrameLayout(this);
        card.addView(pages, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(18);
        card.addView(dots, dlp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        alp.topMargin = dp(22);
        card.addView(actions, alp);

        final TextView skip = new TextView(this);
        skip.setText(tr("跳过"));
        skip.setTextSize(14);
        skip.setTextColor(COLOR_MUTED);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(dp(12), 0, dp(12), 0);
        actions.addView(skip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View spacer = new View(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        final TextView next = new TextView(this);
        next.setTextSize(14);
        next.setTypeface(Typeface.DEFAULT_BOLD);
        next.setGravity(Gravity.CENTER);
        next.setTextColor(0xFFFFFFFF);
        next.setPadding(dp(24), 0, dp(24), 0);
        next.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                roundRect(COLOR_ACCENT, 12), null));
        actions.addView(next, new LinearLayout.LayoutParams(
                dp(116), ViewGroup.LayoutParams.MATCH_PARENT));

        dialog.setContentView(card);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setLayout(dp(328), ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
        renderGuideStep(dialog, pages, dots, next, skip, 0);
        dialog.show();
    }

    private void renderGuideStep(final Dialog dialog, final FrameLayout pages,
                                 final LinearLayout dots, final TextView next,
                                 final TextView skip, final int index) {
        pages.removeAllViews();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(GUIDE_ICONS[index]);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(66), dp(66));
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(icon, ip);

        TextView title = text(GUIDE_TITLES[index], 19, COLOR_TEXT, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(20);
        page.addView(title, tp);

        TextView desc = text(GUIDE_DESCS[index], 13.5f, COLOR_BODY, false);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.topMargin = dp(12);
        page.addView(desc, dp2);
        pages.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dots.removeAllViews();
        for (int i = 0; i < GUIDE_TITLES.length; i++) {
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i == index ? COLOR_ACCENT : COLOR_DIVIDER);
            dot.setBackground(g);
            dots.addView(dot, new LinearLayout.LayoutParams(dp(7), dp(7)));
        }
        for (int i = 0; i < dots.getChildCount(); i++) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) dots.getChildAt(i).getLayoutParams();
            if (i > 0) {
                lp.leftMargin = dp(6);
            }
        }

        final boolean last = index == GUIDE_TITLES.length - 1;
        next.setText(last ? "开始使用" : "下一步");
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (last) {
                    markGuideSeen();
                    dialog.dismiss();
                } else {
                    renderGuideStep(dialog, pages, dots, next, skip, index + 1);
                }
            }
        });
        skip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                markGuideSeen();
                dialog.dismiss();
            }
        });
    }

    private void markGuideSeen() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_GUIDE_SEEN, true).apply();
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setContentDescription("Kizuna");
        logo.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showGuideDialog();
                return true;
            }
        });
        row.addView(logo, new LinearLayout.LayoutParams(dp(50), dp(50)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(12);
        row.addView(titles, tlp);

        TextView title = text("Kizuna", 24, COLOR_TEXT, true);
        titles.addView(title);
        TextView sub = text("媒体 · 文件 · 投屏 · 本机聊天 · Shizuku", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        titles.addView(sub, slp);
        return row;
    }

    private View buildStatusCard() {
        LinearLayout card = card();
        card.setBackground(roundRect(COLOR_CARD, 22));

        // 状态行
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new View(this);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(10), dp(10)));

        statusText = text("服务未开启", 15, COLOR_TEXT, true);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stp.leftMargin = dp(8);
        statusRow.addView(statusText, stp);

        View spacer = new View(this);
        statusRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        portText = text("", 12, COLOR_MUTED, false);
        statusRow.addView(portText);
        card.addView(statusRow);

        // 地址标签
        TextView label = text("在电脑浏览器打开这个地址", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(18);
        card.addView(label, llp);

        // 地址
        urlText = text("—", 19, COLOR_ACCENT, true);
        urlText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        urlText.setTextIsSelectable(true);
        urlText.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(6);
        card.addView(urlText, ulp);

        urlHint = text("开启后，确保电脑与手机连接同一个 Wi-Fi（或手机热点）", 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        card.addView(urlHint, hlp);

        // 按钮行
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(18);
        card.addView(btnRow, blp);

        primaryBtn = new TextView(this);
        primaryBtn.setTextSize(15);
        primaryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        primaryBtn.setGravity(Gravity.CENTER);
        primaryBtn.setTextColor(0xFFFFFFFF);
        primaryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPrimaryClick();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        btnRow.addView(primaryBtn, plp);

        copyBtn = new TextView(this);
        copyBtn.setText(tr("复制地址"));
        copyBtn.setTextSize(15);
        copyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        copyBtn.setGravity(Gravity.CENTER);
        copyBtn.setTextColor(COLOR_ACCENT);
        copyBtn.setPadding(dp(18), 0, dp(18), 0);
        GradientDrawable copyBg = roundRect(COLOR_CARD, 14);
        copyBg.setStroke(dp(1), COLOR_BORDER);
        copyBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), copyBg, null));
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyUrl();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(50));
        clp.leftMargin = dp(10);
        btnRow.addView(copyBtn, clp);

        return card;
    }

    private View buildStatsCard() {
        LinearLayout card = card();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(dp(8), dp(16), dp(8), dp(16));

        photoCountText = addStatCell(card, "0 项", "手机媒体");
        portStatText = addStatCell(card, "8088", "服务端口");
        modelText = addStatCell(card, Build.MODEL == null ? "Android" : Build.MODEL, "手机型号");
        return card;
    }

    private TextView addStatCell(LinearLayout parent, String value, String label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        parent.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = text(value, 15, COLOR_TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setMaxLines(1);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(v);

        TextView l = text(label, 11, COLOR_MUTED, false);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        cell.addView(l, lp);
        return v;
    }

    private View buildStepsCard() {
        LinearLayout card = card();
        card.addView(text("使用步骤", 15, COLOR_TEXT, true));

        String[] steps = {
                "手机和电脑连接同一个 Wi-Fi（或电脑连接手机热点）",
                "点击上方「开启共享」，允许访问图片、视频和音频",
                "在电脑浏览器输入上方地址，首次访问时手机会弹出 6 位配对码；在电脑网页输入后即可长期访问",
                "配对成功后，即可浏览、播放、下载手机媒体，也可以把电脑文件上传到手机",
                "可选：在本页开启投屏并授权录屏，再开启无障碍控制；之后就能在电脑网页上查看屏幕并远程点击、滑动和输入文字"
        };
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(12);
            card.addView(row, rlp);

            TextView num = new TextView(this);
            num.setText(String.valueOf(i + 1));
            num.setTextSize(12);
            num.setTextColor(COLOR_ACCENT);
            num.setTypeface(Typeface.DEFAULT_BOLD);
            num.setGravity(Gravity.CENTER);
            num.setBackground(roundRect(COLOR_ACCENT_SOFT, 10));
            row.addView(num, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView desc = text(steps[i], 13, COLOR_BODY, false);
            desc.setLineSpacing(dp(3), 1f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dlp.leftMargin = dp(10);
            row.addView(desc, dlp);
        }
        return card;
    }

    private View buildLogCard() {
        LinearLayout card = card();
        card.addView(text("最近动态", 15, COLOR_TEXT, true));

        logText = text("", 13, COLOR_BODY, false);
        logText.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        card.addView(logText, lp);
        return card;
    }

    // ------------------------------------------------------------------ 交互逻辑

    private void onPrimaryClick() {
        if (ServerManager.isRunning()) {
            if (screenCapture != null) {
                screenCapture.stop();
            }
            stopService(new Intent(this, PhotoServerService.class));
            statusText.setText(tr("正在停止…"));
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refreshUi();
                }
            }, 400);
        } else {
            ensurePermissionsThenStart();
        }
    }

    private void onScreenClick() {
        if (!ServerManager.isRunning()) {
            Toast.makeText(this, tr("请先开启共享服务"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (screenCapture != null && screenCapture.isRunning()) {
            screenCapture.stop();
            Toast.makeText(this, tr("已停止投屏"), Toast.LENGTH_SHORT).show();
            refreshControlUi();
            return;
        }
        try {
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (manager == null) {
                Toast.makeText(this, tr("设备不支持录屏投屏"), Toast.LENGTH_LONG).show();
                return;
            }
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_SCREEN);
        } catch (Exception e) {
            Toast.makeText(this, tr("无法打开录屏授权：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void onAccessClick() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(this, tr("请在「已下载的服务」中找到 Kizuna 远程控制并开启"), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, tr("无法打开无障碍设置：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void refreshControlUi() {
        if (screenStatusText == null || screenBtn == null || accessBtn == null) {
            return;
        }
        boolean screenRunning = screenCapture != null && screenCapture.isRunning();
        boolean accessReady = RemoteControlService.isReady();
        boolean accessEnabled = RemoteControlService.isEnabled(this);
        screenStatusText.setText(screenRunning
                ? "投屏已开启 · 电脑网页可以查看并控制手机屏幕"
                : "投屏未开启");
        screenStatusText.setTextColor(screenRunning ? COLOR_SUCCESS : COLOR_MUTED);
        screenBtn.setText(screenRunning ? "停止投屏" : "开启投屏");
        boolean canScreen = ServerManager.isRunning() || screenRunning;
        screenBtn.setEnabled(canScreen);
        screenBtn.setAlpha(canScreen ? 1f : 0.45f);
        accessBtn.setText(accessEnabled
                ? (accessReady ? "无障碍控制：已开启" : "无障碍控制：已启用，等待连接")
                : "无障碍控制：去开启");
        accessBtn.setTextColor(accessEnabled && accessReady ? COLOR_SUCCESS : COLOR_ACCENT);
    }

    /** 接收其他 App（如微信）通过系统分享面板发来的文字或文件，并写入本机聊天。 */
    private void handleShareIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return;
        }
        final String sharedText = sharedTextFromIntent(intent);
        final ArrayList<Uri> sharedUris = sharedUrisFromIntent(intent);
        // 清掉本条分享 Intent，避免 Activity 重建时重复导入。
        setIntent(new Intent(this, MainActivity.class));
        if (sharedText.isEmpty() && sharedUris.isEmpty()) {
            Toast.makeText(this, tr("没有可分享的内容"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (preferencesOpen) {
            closePreferencesPage();
        }
        showTab(1);
        setChatBusy(true, "正在导入分享内容…");
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String firstError = null;
                int imported = 0;
                if (!sharedUris.isEmpty()) {
                    int index = 0;
                    for (Uri uri : sharedUris) {
                        try {
                            String name = queryDisplayName(app, uri);
                            JSONObject saved = saveChatUri(app, uri, name);
                            JSONObject attachment = new JSONObject();
                            attachment.put("path", saved.optString("path", ""));
                            attachment.put("name", saved.optString("name", name));
                            attachment.put("size", saved.optLong("size", 0));
                            String caption = index == 0 ? sharedText : "";
                            ChatStore.addFromPhone(app, caption, attachment);
                            imported++;
                        } catch (Exception e) {
                            if (firstError == null) {
                                firstError = e.getMessage() == null ? "导入失败" : e.getMessage();
                            }
                        }
                        index++;
                    }
                } else {
                    try {
                        ChatStore.addFromPhone(app, sharedText, null);
                        imported = 1;
                    } catch (Exception e) {
                        firstError = e.getMessage() == null ? "导入失败" : e.getMessage();
                    }
                }
                final String failure = firstError;
                final int count = imported;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setChatBusy(false, null);
                        if (count == 0 && failure != null) {
                            Toast.makeText(MainActivity.this, tr("分享失败：") + failure,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (count > 0) {
                            Toast.makeText(MainActivity.this, tr("已分享到聊天（") + count + tr(" 项）"),
                                    Toast.LENGTH_SHORT).show();
                        }
                        refreshChat(false);
                        if (currentTab != 1) {
                            showTab(1);
                        }
                    }
                });
            }
        }).start();
    }

    private String sharedTextFromIntent(Intent intent) {
        String text = "";
        CharSequence direct = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (direct != null) {
            text = direct.toString();
        }
        if (text.trim().isEmpty()) {
            String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            if (subject != null) {
                text = subject;
            }
        }
        if (text.length() > 4000) {
            text = text.substring(0, 4000);
        }
        return text;
    }

    private ArrayList<Uri> sharedUrisFromIntent(Intent intent) {
        ArrayList<Uri> uris = new ArrayList<Uri>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) {
                uris.addAll(list);
            }
        } else {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                uris.add(uri);
            }
        }
        if (uris.isEmpty() && intent.getClipData() != null) {
            ClipData clip = intent.getClipData();
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) {
                    uris.add(uri);
                }
            }
        }
        return uris;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CHAT_FILE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                uploadChatAttachment(data.getData());
            }
            return;
        }
        if (requestCode != REQ_SCREEN) {
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, tr("未授权录屏，无法开启投屏"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ServerManager.isRunning()) {
            Toast.makeText(this, tr("请先开启共享服务"), Toast.LENGTH_SHORT).show();
            return;
        }
        Intent service = new Intent(this, PhotoServerService.class);
        service.setAction(PhotoServerService.ACTION_START_SCREEN);
        service.putExtra(PhotoServerService.EXTRA_RESULT_CODE, resultCode);
        service.putExtra(PhotoServerService.EXTRA_RESULT_DATA, data);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(service);
            } else {
                startService(service);
            }
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refreshControlUi();
                }
            }, 700);
        } catch (Exception e) {
            Toast.makeText(this, tr("投屏启动失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void ensurePermissionsThenStart() {
        List<String> req = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(PERM_READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                req.add(PERM_READ_MEDIA_IMAGES);
            }
            if (checkSelfPermission(PERM_READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                req.add(PERM_READ_MEDIA_VIDEO);
            }
            if (checkSelfPermission(PERM_READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                req.add(PERM_READ_MEDIA_AUDIO);
            }
        } else if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            req.add(android.Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            req.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(PERM_POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            req.add(PERM_POST_NOTIFICATIONS);
        }
        if (!req.isEmpty()) {
            pendingStart = true;
            requestPermissions(req.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        startServer();
    }

    private boolean hasMediaPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(PERM_READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
            if (checkSelfPermission(PERM_READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
            if (checkSelfPermission(PERM_READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
            return Build.VERSION.SDK_INT >= 34
                    && checkSelfPermission(PERM_READ_MEDIA_VISUAL_USER_SELECTED)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) {
            return;
        }
        boolean shouldStart = pendingStart;
        pendingStart = false;
        if (!hasMediaPermission()) {
            if (shouldStart) {
                Toast.makeText(this, tr("需要允许访问图片、视频或音频，才能共享手机媒体"), Toast.LENGTH_LONG).show();
            }
            refreshUi();
            return;
        }
        if (shouldStart) {
            startServer();
        }
    }

    private void startServer() {
        statusText.setText(tr("正在开启…"));
        Intent intent = new Intent(this, PhotoServerService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Exception e) {
            Toast.makeText(this, tr("启动失败：") + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshUi();
                loadStats();
                refreshControlUi();
                refreshSettingsPage();
            }
        }, 500);
    }

    private void copyUrl() {
        String url = ServerManager.getUrl();
        if (url == null || url.isEmpty()) {
            Toast.makeText(this, tr("服务尚未开启"), Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Kizuna 地址", url));
            Toast.makeText(this, tr("地址已复制"), Toast.LENGTH_SHORT).show();
        }
    }

    private void loadStats() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Context app = getApplicationContext();
                final long count = PhotoStore.countPhotos(app)
                        + MediaLibrary.countVideos(app) + MediaLibrary.countAudios(app);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        photoCountText.setText(count + " 项");
                    }
                });
            }
        }, "Kizuna-stats").start();
    }

    // ------------------------------------------------------------------ 状态刷新

    private void refreshUi() {
        boolean running = ServerManager.isRunning();
        String url = ServerManager.getUrl();

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(running ? COLOR_SUCCESS : COLOR_OFFLINE);
        statusDot.setBackground(dot);

        statusText.setText(tr(running ? "服务已开启，等待电脑访问" : "服务未开启"));
        statusText.setTextColor(running ? COLOR_SUCCESS : COLOR_TEXT);

        int port = ServerManager.getPort();
        portText.setText(running && port > 0 ? "端口 " + port : "");
        portStatText.setText(running && port > 0 ? String.valueOf(port) : "8088");

        if (running && url != null && !url.isEmpty()) {
            urlText.setText(url);
            urlText.setTextColor(COLOR_ACCENT);
            urlHint.setTextColor(COLOR_MUTED);
            List<String> alts = ServerManager.getAltUrls();
            if (alts != null && !alts.isEmpty()) {
                StringBuilder sb = new StringBuilder("在电脑浏览器地址栏输入上面的地址；如果打不开，可尝试：");
                for (int i = 0; i < alts.size(); i++) {
                    if (i > 0) {
                        sb.append("、");
                    }
                    sb.append(alts.get(i));
                }
                urlHint.setText(sb.toString());
            } else {
                urlHint.setText(tr("在电脑浏览器地址栏输入上面的地址（同一 Wi-Fi 下）"));
            }
        } else {
            urlText.setText("—");
            urlText.setTextColor(COLOR_HINT);
            String err = ServerManager.getLastError();
            if (err != null && !err.isEmpty()) {
                urlHint.setTextColor(COLOR_DANGER);
                urlHint.setText(tr("启动失败：" + err + "。请再点一次「开启共享」重试"));
            } else {
                urlHint.setTextColor(COLOR_MUTED);
                urlHint.setText(tr("开启后，确保电脑与手机连接同一个 Wi-Fi（或手机热点）"));
            }
        }

        if (running) {
            primaryBtn.setText(tr("停止共享"));
            primaryBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000),
                    roundRect(COLOR_DARK_BTN, 14), null));
        } else {
            primaryBtn.setText(tr("开启共享"));
            primaryBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                    roundRect(COLOR_ACCENT, 14), null));
        }
        copyBtn.setAlpha(running ? 1f : 0.45f);
        copyBtn.setEnabled(running);
        refreshControlUi();
    }

    private void renderLogs() {
        if (logs.isEmpty()) {
            logText.setText(tr("暂无动态。\n电脑打开网页后，这里会显示上传、下载、删除等记录。"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < logs.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(logs.get(i));
        }
        logText.setText(sb.toString());
    }

    @Override
    public void onServerChanged() {
        refreshUi();
        loadStats();
        if (currentTab == 1) {
            refreshChat(false);
        } else if (currentTab == 2) {
            refreshSettingsPage();
            refreshDeviceList();
        }
    }

    @Override
    public void onServerEvent(String message) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        logs.add(0, time + "  " + message);
        while (logs.size() > 6) {
            logs.remove(logs.size() - 1);
        }
        AppLog.add(this, message);
        renderLogs();
    }

    // ------------------------------------------------------------------ 小工具

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String content, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(content == null ? "" : tr(content));
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        c.setBackground(roundRect(COLOR_CARD, 20));
        c.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private GradientDrawable roundRect(int fill, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusDp * getResources().getDisplayMetrics().density);
        return g;
    }
}
