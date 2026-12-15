package com.xiaojw.dpadavc;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class DpadAvcService extends AccessibilityService {

    public static final String TAG = "DpadAvc";
    private static final String ACTION = "android.intent.action.AUTO_VIDEO_BUTTON";
    private static final String EXTRA_KEY = "android.intent.extra.KEY_EVENT";
    private static final String AVC_PKG = "com.byd.avc";
    /**
     * 空调界面识别：各家车机空调 app 包名不一，命中其一即视为空调界面。
     * 本车（DiLink 3.0 / Android 10）是 priv-app/AirConditioning 的 com.byd.airconditioning，
     * 其余是常见变体与旧车型；都命不中时再看窗口标题兜底。
     */
    private static final String[] AC_PKGS = {
            "com.byd.airconditioning", "com.byd.ac", "com.byd.hvac",
            "com.byd.vehiclecontrol", "com.byd.accontrol", "com.byd.climate",
            "com.byd.aircondition", "com.byd.acpanel"
    };
    private static final String CH_KEEPALIVE = "dpadavc_keepalive";

    static volatile DpadAvcService sInst;
    static volatile Context sCtx;

    /** root 重放原键值时的回声窗口：窗口内同键值事件直接放行，避免自我递归 */
    private static volatile int replayCode = -1;
    private static volatile long replayAt = 0;

    static void markReplay(int code) {
        replayCode = code;
        replayAt = android.os.SystemClock.uptimeMillis();
    }

    private static boolean isReplayEcho(int code) {
        return code == replayCode && android.os.SystemClock.uptimeMillis() - replayAt < 1000;
    }

    private File hbFile;
    private File logFile;
    private volatile boolean avcForeground = false;
    private volatile boolean acForeground = false;
    /** 最近一次窗口切换上报的前台包名，供「指定应用生效」条件判定 */
    private volatile String fgPkg = "";
    private boolean beatStarted = false;
    private long lastKeyLog = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final KeyRouter router = new KeyRouter(this);

    private final Runnable beatRun = new Runnable() {
        @Override
        public void run() {
            beat("BOUND");
            handler.postDelayed(this, 10000L);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInst = this;
        sCtx = this;
        BydCar.init(this);
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            info = new AccessibilityServiceInfo();
        }
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_VISUAL;
        info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                | AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        info.notificationTimeout = 50L;
        setServiceInfo(info);

        logFile = new File(getFilesDir(), "dpadavc.log");
        hbFile = new File(getFilesDir(), "hb");
        startKeepAlive();
        beat("BOUND");
        if (!beatStarted) {
            beatStarted = true;
            handler.postDelayed(beatRun, 10000L);
        }
        log("service connected v2.5 (custom keys + 360 + cmd)");
        // 语音排查：顺手记一条当前音频状态，事后看日志就能判断「小迪不响」是不是静音/音量造成的
        log("audio state: musicMute=" + CmdRun.mediaMuted()
                + " vol=" + CmdRun.mediaVolumePercent() + "%");
        // 提前把小迪 TTS 私有通道连上，第一次播报不用等 bind
        BydTts.ensureBound(this);
    }

    private void beat(String state) {
        if (hbFile == null) {
            return;
        }
        try {
            FileWriter w = new FileWriter(hbFile, false);
            w.write(System.currentTimeMillis() + " " + state);
            w.close();
        } catch (Throwable ignored) {
        }
    }

    private void startKeepAlive() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(CH_KEEPALIVE, "后台保活", 1);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            startForeground(1, new Notification.Builder(this, CH_KEEPALIVE)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle("方向盘按键助手运行中")
                    .setOngoing(true)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed: " + t);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // 360 浮层弹出/收起常常只发窗口变化事件，不切前台 Activity：这里按实时窗口列表校正
            if (!avcForeground) {
                int st = avcWindowState();
                if (st == 1) {
                    avcForeground = true;
                    log("AVC window detected (windows changed)");
                }
            }
            return;
        }
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        CharSequence pkg = event.getPackageName();
        String cur = pkg == null ? "" : pkg.toString();
        if (!cur.equals(fgPkg)) {
            fgPkg = cur;
        }
        boolean fg = pkg != null && AVC_PKG.contentEquals(pkg);
        if (fg != avcForeground) {
            avcForeground = fg;
            log("AVC foreground=" + fg);
            if (!fg) {
                router.reset();
            }
        }
        boolean afg = pkg != null && isAcPkg(pkg);
        if (afg != acForeground) {
            acForeground = afg;
            log("AC foreground=" + afg + (afg ? " (" + pkg + ")" : ""));
            if (!afg) {
                router.reset();
            }
        }
    }

    private static boolean isAcPkg(CharSequence pkg) {
        for (String p : AC_PKGS) {
            if (p.contentEquals(pkg)) {
                return true;
            }
        }
        return false;
    }

    /** 空调浮层兜底：窗口标题里出现「空调」/「AirCondition」即算空调界面 */
    private static boolean isAcTitle(AccessibilityWindowInfo w) {
        try {
            CharSequence title = w.getTitle();
            if (title == null) {
                return false;
            }
            String s = title.toString().toLowerCase(Locale.US);
            return s.contains("空调") || s.contains("aircondition") || s.contains("air condition");
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event == null) {
            return false;
        }
        int code = event.getKeyCode();
        int action = event.getAction();
        int repeat = event.getRepeatCount();

        if (isReplayEcho(code)) {
            return false; // 自己注入的原键值，原样交给系统
        }

        if (KeyBus.shouldSwallow(code)) {
            return true; // 刚学习完这个键，残余的抬起事件一并吃掉
        }

        // 学习页 / 测试页：把所有按键整个吃掉，一个都不许漏给系统。
        // 漏出去的后果很具体：按到 288 会开 360、按 293 会切任务、按 291/292 会回主页/返回，
        // 页面被顶掉之后就再也收不到后续按键，表现出来就是「没识别到按键」。
        // 唯一放行返回键，否则进了页面出不来；页面内的返回箭头照常可用。
        if (KeyBus.learnMode || KeyBus.testMode) {
            if (code == KeyEvent.KEYCODE_BACK) {
                return false;
            }
            // 先记下当前模式：emit 会回调到界面，学习页会立刻把 learnMode 关掉，
            // 等打完日志再读就变成「测试模式」了
            final boolean learning = KeyBus.learnMode;
            KeyBus.emit(code, action, repeat);
            if (action == KeyEvent.ACTION_DOWN && repeat == 0
                    && System.currentTimeMillis() - lastKeyLog > 1000) {
                lastKeyLog = System.currentTimeMillis();
                log("key=" + code + " (" + Keys.nameOf(code) + ") "
                        + (learning ? "学习模式已拦截" : "测试模式已拦截"));
            }
            return true;
        }

        boolean consumed = false;
        try {
            consumed = router.handle(event);
        } catch (Throwable t) {
            log("router error: " + t);
        }

        if (action == KeyEvent.ACTION_DOWN && repeat == 0) {
            long now = System.currentTimeMillis();
            if (now - lastKeyLog > 2000) {
                lastKeyLog = now;
                log("key=" + code + " (" + Keys.nameOf(code) + ") consumed=" + consumed);
            }
        }
        return consumed;
    }

    /** @return 1=360/空调窗口在屏, 0=明确不在屏, -1=取不到窗口信息 */
    private int windowState(boolean ac) {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null || windows.isEmpty()) {
                return -1;
            }
            int roots = 0;
            for (AccessibilityWindowInfo w : windows) {
                AccessibilityNodeInfo root = null;
                try {
                    root = w.getRoot();
                } catch (Throwable ignored) {
                }
                if (root != null) {
                    roots++;
                    CharSequence pkg = root.getPackageName();
                    boolean hit = pkg != null && (ac ? isAcPkg(pkg) : AVC_PKG.contentEquals(pkg));
                    if (hit) {
                        return 1;
                    }
                    if (ac && pkg != null && AVC_PKG.contentEquals(pkg)) {
                        continue; // 360 影像窗口不参与空调标题兜底，免得把视角切换挤掉
                    }
                }
                // 空调浮层有时挂在别的进程（launcher/SystemUI）下，包名对不上 → 用窗口标题兜底
                if (ac && isAcTitle(w)) {
                    return 1;
                }
            }
            return roots > 0 ? 0 : -1;
        } catch (Throwable t) {
            Log.w(TAG, "getWindows failed: " + t);
            return -1;
        }
    }

    private int avcWindowState() {
        return windowState(false);
    }

    boolean isAvcVisibleNow() {
        if (avcWindowState() == 1) {
            return true;
        }
        // 取不到窗口列表时，回退到窗口事件维护的状态（并集更保守，避免功能失效）
        return avcForeground;
    }

    /** 最近一次窗口事件上报的前台包名；尚无事件时为空串 */
    String fgPackage() {
        return fgPkg;
    }

    boolean isAcVisibleNow() {
        if (windowState(true) == 1) {
            return true;
        }
        return acForeground;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        log("service unbind (系统可能要断开无障碍)");
        beat("UNBOUND");
        stopForeground(true);
        sInst = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() {
        log("service interrupted (无障碍被系统中断)");
        Log.i(TAG, "interrupted");
    }

    @Override
    public void onDestroy() {
        log("service destroyed");
        sInst = null;
        super.onDestroy();
    }

    // ---------------- 供动作层调用 ----------------

    static void sendAvc(int code) {
        try {
            Context ctx = sInst != null ? sInst : App.ctx();
            if (ctx == null) {
                return;
            }
            Intent it = new Intent(ACTION);
            it.putExtra(EXTRA_KEY, code);
            it.setPackage(AVC_PKG);
            ctx.sendBroadcast(it);
        } catch (Throwable t) {
            logStatic("sendAvc failed " + code + " : " + t);
        }
    }

    /** 进入学习/测试页时清掉还在等待的手势，免得刚进去就冒出上一次的单击/长按 */
    static void resetKeys() {
        DpadAvcService s = sInst;
        if (s != null) {
            s.router.reset();
        }
    }

    static void global(String key) {
        DpadAvcService s = sInst;
        if (s == null) {
            logStatic("global " + key + " skipped: service not connected");
            return;
        }
        int action;
        if ("back".equals(key)) {
            action = GLOBAL_ACTION_BACK;
        } else if ("home".equals(key)) {
            action = GLOBAL_ACTION_HOME;
        } else if ("recents".equals(key)) {
            action = GLOBAL_ACTION_RECENTS;
        } else if ("notif".equals(key)) {
            action = GLOBAL_ACTION_NOTIFICATIONS;
        } else if ("qs".equals(key)) {
            action = GLOBAL_ACTION_QUICK_SETTINGS;
        } else if ("split".equals(key)) {
            action = GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN;
        } else {
            return;
        }
        try {
            s.performGlobalAction(action);
        } catch (Throwable t) {
            logStatic("global " + key + " failed : " + t);
        }
    }

    /** 模拟点击（指令「点击:xXy」用） */
    void tapAt(final int x, final int y) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 24) {
                return;
            }
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x, y);
            android.accessibilityservice.GestureDescription.StrokeDescription stroke =
                    new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 40);
            android.accessibilityservice.GestureDescription gd =
                    new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(stroke).build();
            dispatchGesture(gd, null, null);
        } catch (Throwable t) {
            log("tap failed : " + t);
        }
    }

    static void toast(final String msg) {
        final Context ctx = sInst != null ? sInst : App.ctx();
        if (ctx == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    static void logStatic(String msg) {
        DpadAvcService s = sInst;
        if (s != null) {
            s.log(msg);
        } else {
            Log.i(TAG, msg);
        }
    }

    static boolean running() {
        return sInst != null;
    }

    void log(String msg) {
        Log.i(TAG, msg);
        if (logFile == null) {
            logFile = new File(getFilesDir(), "dpadavc.log");
        }
        try {
            // 轮转：超过 256KB 时保留后半段（最近上下文），不再整文件清空
            if (logFile.length() > 262144) {
                byte[] keep = readTail(logFile, 131072);
                FileWriter w = new FileWriter(logFile, false);
                w.write("");
                w.close();
                if (keep != null) {
                    java.io.FileOutputStream o = new java.io.FileOutputStream(logFile, true);
                    o.write(keep);
                    o.close();
                }
            }
            String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            FileWriter w = new FileWriter(logFile, true);
            w.write(ts + " " + msg + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

    /** 读文件末尾 n 字节（轮转用）；失败返回 null */
    private static byte[] readTail(File f, int n) {
        try {
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            long len = raf.length();
            long start = Math.max(0, len - n);
            if (start > 0) {
                raf.seek(start);
            }
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            raf.close();
            // 对齐到下一行行首，避免轮转后开头是半行
            int skip = 0;
            if (start > 0) {
                while (skip < buf.length && buf[skip] != '\n') {
                    skip++;
                }
                skip++;
            }
            return skip >= buf.length ? new byte[0] : java.util.Arrays.copyOfRange(buf, skip, buf.length);
        } catch (Throwable t) {
            return null;
        }
    }
}
