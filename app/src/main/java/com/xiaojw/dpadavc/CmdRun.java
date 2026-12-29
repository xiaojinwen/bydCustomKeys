package com.xiaojw.dpadavc;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;

import java.util.List;
import java.util.Locale;

/**
 * 指令要落地用到的系统能力。全部静默失败并写日志，绝不抛给按键回调。
 * 需要 root 的部分统一走 Shell（模块自带 su）。
 */
final class CmdRun {

    private static TextToSpeech tts;
    private static boolean ttsReady;
    /** init 失败过就不再重试，直接提示 */
    private static boolean ttsBroken;
    /** init 是异步的，还没就绪时要说的话先存在这 */
    private static String pendingText;
    /** 选中的标准 TTS 引擎包名（null = 系统默认引擎） */
    private static String ttsEnginePkg;
    /** 上一次实际走的通道：relay / std:<pkg> / toast */
    private static String lastPath = "";

    private CmdRun() {
    }

    // ---------------- 360 ----------------

    static void avc(int code) {
        DpadAvcService.sendAvc(code);
    }

    /**
     * 调出全景影像。
     *
     * <p>老做法是 {@code input keyevent 288}（「全景影像键」），但 AVC 里根本没有 288 这个分支：
     * 它收到 keycode 只会转成消息切模式，**从不拉起界面** —— 所以「启动360」一直是哑的。
     * 现在按可靠度依次尝试：
     * <ol>
     *   <li>显式启动 {@code com.byd.avc/.AutoVideoActivity}（等同点桌面 360 图标）；</li>
     *   <li>root {@code am start}（应用被裁权限时的兜底）；</li>
     *   <li>最后才发 keyevent 294（AVC 自己认的全景键）＋ 288（老车型）。</li>
     * </ol>
     * 界面起来后补一个 3001（前视 2D），避免停在上一轮的奇怪视角。
     */
    static boolean avcLaunch(Context ctx) {
        boolean started = false;
        try {
            Intent it = new Intent(Intent.ACTION_MAIN);
            it.setComponent(new android.content.ComponentName(
                    "com.byd.avc", "com.byd.avc.AutoVideoActivity"));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            (ctx != null ? ctx : App.ctx()).startActivity(it);
            started = true;
            DpadAvcService.logStatic("启动360：显式 Activity 已发出");
        } catch (Throwable t) {
            DpadAvcService.logStatic("启动360：显式 Activity 失败 " + t + "，改走 am start");
        }
        if (!started) {
            shell("am start -n com.byd.avc/.AutoVideoActivity");
            started = true;
        }
        // 起界面要一点时间，稍后再选视角；失败就再补一次按键
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(1200);
                } catch (Throwable ignored) {
                }
                DpadAvcService.sendAvc(3001);
            }
        }).start();
        return started;
    }

    /** 拉起 360 失败时的兜底：AVC 自己认的全景键 294，再不行用老车型的 288 */
    static void avcLaunchByKey() {
        shell("input keyevent 294");
        shell("input keyevent 288");
    }

    static void avcExit() {
        DpadAvcService.global("back");
    }

    // ---------------- 应用 ----------------

    static boolean pkgExists(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 按候选包名依次尝试启动，成功一个就停 */
    static boolean startFirst(Context ctx, String... pkgs) {
        for (String p : pkgs) {
            if (pkgExists(ctx, p)) {
                startApp(ctx, p);
                return true;
            }
        }
        return false;
    }

    /** 包名或应用名 -> 包名 */
    static String resolvePkg(Context ctx, String s) {
        if (!KeyConfig.filled(s)) {
            return null;
        }
        String q = s.trim();
        try {
            ctx.getPackageManager().getPackageInfo(q, 0);
            return q;
        } catch (Throwable ignored) {
        }
        String hit = findLabel(ctx, q);
        if (hit != null) {
            return hit;
        }
        // 常见别名
        if (q.equals("微信")) {
            return "com.tencent.mm";
        }
        if (q.equals("高德") || q.equals("高德地图") || q.equals("高德车机版")) {
            return "com.autonavi.amapauto";
        }
        if (q.equals("百度地图")) {
            return "com.baidu.BaiduMap";
        }
        if (q.equals("QQ音乐")) {
            return "com.tencent.qqmusic";
        }
        if (q.equals("网易云音乐")) {
            return "com.netease.cloudmusic";
        }
        return null;
    }

    private static String findLabel(Context ctx, String q) {
        try {
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> list = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : list) {
                CharSequence label = pm.getApplicationLabel(ai);
                if (label != null && label.toString().contains(q)) {
                    return ai.packageName;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String launcherComp(Context ctx, String pkg) {
        try {
            Intent it = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (it != null && it.getComponent() != null) {
                return it.getComponent().flattenToString();
            }
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            main.setPackage(pkg);
            List<ResolveInfo> rs = ctx.getPackageManager().queryIntentActivities(main, 0);
            if (rs != null && rs.size() > 0) {
                return rs.get(0).activityInfo.packageName + "/" + rs.get(0).activityInfo.name;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static void startApp(Context ctx, String nameOrPkg) {
        String pkg = resolvePkg(ctx, nameOrPkg);
        if (pkg == null) {
            DpadAvcService.toast("找不到应用：" + nameOrPkg);
            return;
        }
        String comp = launcherComp(ctx, pkg);
        if (comp != null) {
            DpadAvcService.toast("启动 " + App.labelOf(pkg));
            CmdRun.shell("am start -n " + comp);
        } else {
            CmdRun.shell("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
        }
    }

    /** 自由窗口（windowingMode 5）：车机支持时以小窗打开 */
    static void smallWindow(Context ctx, String nameOrPkg) {
        String pkg = resolvePkg(ctx, nameOrPkg);
        if (pkg == null) {
            DpadAvcService.toast("找不到应用：" + nameOrPkg);
            return;
        }
        String comp = launcherComp(ctx, pkg);
        if (comp == null) {
            DpadAvcService.toast("该应用不支持小窗");
            return;
        }
        shell("am start --windowingMode 5 -n " + comp);
    }

    /** 投屏到副屏（display 1） */
    static void castTo(Context ctx, String nameOrPkg) {
        String pkg = resolvePkg(ctx, nameOrPkg);
        if (pkg == null) {
            DpadAvcService.toast("找不到应用：" + nameOrPkg);
            return;
        }
        String comp = launcherComp(ctx, pkg);
        if (comp == null) {
            DpadAvcService.toast("该应用不支持投屏");
            return;
        }
        shell("am start --display 1 -n " + comp);
    }

    static void forceStop(String nameOrPkg) {
        Context ctx = App.ctx();
        String pkg = ctx == null ? nameOrPkg : resolvePkg(ctx, nameOrPkg);
        if (pkg == null) {
            pkg = nameOrPkg;
        }
        shell("am force-stop " + pkg);
        DpadAvcService.toast("已关闭 " + App.labelOf(pkg));
    }

    static void setEnabled(String nameOrPkg, boolean enable) {
        Context ctx = App.ctx();
        String pkg = ctx == null ? nameOrPkg : resolvePkg(ctx, nameOrPkg);
        if (pkg == null) {
            pkg = nameOrPkg;
        }
        shell("pm " + (enable ? "enable " : "disable-user --user 0 ") + pkg);
        DpadAvcService.toast((enable ? "已启用 " : "已禁用 ") + App.labelOf(pkg));
    }

    static void openComponent(Context ctx, String comp) {
        shell("am start -n " + comp);
    }

    // ---------------- 媒体 / 音量 ----------------

    static void key(int code) {
        if (code > 0) {
            shell("input keyevent " + code);
        }
    }

    static void volume(int percent) {
        try {
            AudioManager am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int v = Math.round(Math.max(0, Math.min(100, percent)) * max / 100f);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
            DpadAvcService.toast("音量 " + percent + "%");
        } catch (Throwable t) {
            DpadAvcService.logStatic("volume failed: " + t);
        }
    }

    /** 媒体流是否静音；读不到按「没静音」处理 */
    static boolean mediaMuted() {
        try {
            AudioManager am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.isStreamMute(AudioManager.STREAM_MUSIC);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 当前媒体音量百分比；失败返回 -1 */
    static int mediaVolumePercent() {
        try {
            AudioManager am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            return max <= 0 ? -1 : Math.round(cur * 100f / max);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 静音 / 取消静音。
     * 以前是 su + input keyevent 113：既要起一个 root shell（车机上 300ms~1s），
     * 又是整车静音键，连带把小迪语音一起掐掉。现在直接改媒体流：
     * 零延迟，而且只影响音乐，语音助手照常说话。
     */
    static void muteToggle() {
        try {
            AudioManager am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                DpadAvcService.toast("取不到音频服务");
                return;
            }
            boolean muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    muted ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
            DpadAvcService.logStatic("静音 -> " + (muted ? "恢复声音" : "媒体静音")
                    + "（音量 " + mediaVolumePercent() + "%）");
            DpadAvcService.toast(muted ? "已恢复声音" : "已静音");
        } catch (Throwable t) {
            // 极少数车机不让普通应用改流音量，退回原车静音键
            DpadAvcService.logStatic("muteToggle 走系统接口失败，退回静音键: " + t);
            key(113);
        }
    }

    /** 解除静音：媒体流和系统流一起放开，用于「静音后忘了再按一次」的救场 */
    static void unmuteMedia() {
        AudioManager am = null;
        try {
            am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable ignored) {
        }
        if (am == null) {
            DpadAvcService.toast("取不到音频服务");
            return;
        }
        try {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        } catch (Throwable ignored) {
        }
        try {
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0);
        } catch (Throwable ignored) {
        }
        DpadAvcService.logStatic("解除静音，音量 " + mediaVolumePercent() + "%");
        DpadAvcService.toast("已解除静音");
    }

    /** 音量 ±1 档：直接调流音量，同样免掉 root shell 的延迟 */
    static void volumeStep(int dir) {
        try {
            AudioManager am = (AudioManager) App.ctx().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return;
            }
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI);
            DpadAvcService.logStatic("音量 " + (dir > 0 ? "+" : "-") + " -> " + mediaVolumePercent() + "%");
        } catch (Throwable t) {
            key(dir > 0 ? 115 : 114);
        }
    }

    // ---------------- 系统 ----------------

    static void brightness(int percent) {
        int p = Math.max(0, Math.min(100, percent));
        shell("settings put system screen_brightness_mode 0");
        shell("settings put system screen_brightness " + Math.round(p * 255 / 100f));
        DpadAvcService.toast("屏幕亮度 " + p + "%");
    }

    static void screenshot() {
        String path = "/sdcard/Pictures/dpadavc_"
                + new java.text.SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new java.util.Date())
                + ".png";
        shell("mkdir -p /sdcard/Pictures; screencap -p " + path);
        DpadAvcService.toast("已截图 " + path);
    }

    static void screenOff() {
        // 灭屏后按方向盘任意键可点亮（无障碍在线时按键盘事件会唤醒）
        shell("input keyevent 26");
    }

    static void wifi(boolean on) {
        shell("svc wifi " + (on ? "enable" : "disable"));
        DpadAvcService.toast(on ? "WIFI 已打开" : "WIFI 已关闭");
    }

    static void adbTcp(boolean on) {
        if (on) {
            shell("setprop service.adb.tcp.port 5555; stop adb; start adb; setprop ctl.restart adbd");
            DpadAvcService.toast("无线 ADB 已开启（5555）");
        } else {
            shell("setprop service.adb.tcp.port -1; stop adb; start adb");
            DpadAvcService.toast("无线 ADB 已关闭");
        }
    }

    static void immersive(boolean on) {
        shell("settings put global policy_control "
                + (on ? "immersive.full=*" : "null*"));
        DpadAvcService.toast(on ? "已全屏显示" : "已退出全屏");
    }

    static void immersiveToggle() {
        String cur = null;
        try {
            cur = Settings.Global.getString(App.ctx().getContentResolver(), "policy_control");
        } catch (Throwable ignored) {
        }
        boolean full = cur != null && cur.contains("immersive.full=*");
        immersive(!full);
    }

    static void navBarToggle() {
        String cur = null;
        try {
            cur = Settings.Global.getString(App.ctx().getContentResolver(), "policy_control");
        } catch (Throwable ignored) {
        }
        boolean hidden = cur != null && cur.contains("immersive.navigation=*");
        shell("settings put global policy_control "
                + (hidden ? "null*" : "immersive.navigation=*"));
        DpadAvcService.toast(hidden ? "已显示导航栏" : "已隐藏导航栏");
    }

    static void killAll() {
        shell("am kill-all");
        DpadAvcService.toast("已清理后台");
    }

    static void openSettings(String action) {
        try {
            Intent it = new Intent(action);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            App.ctx().startActivity(it);
        } catch (Throwable t) {
            DpadAvcService.logStatic("settings " + action + " failed: " + t);
        }
    }

    static void tap(int x, int y) {
        DpadAvcService svc = DpadAvcService.sInst;
        if (svc != null) {
            svc.tapAt(x, y);
        }
    }

    /**
     * 语音播报。优先走小迪私有通道（车机上唯一真能出声的路），不行再退系统 TTS。
     * 详见 {@link BydTts} 里的注释：标准 TTS 引擎对小迪是不放行的。
     */
    static void speak(final String text) {
        if (!KeyConfig.filled(text)) {
            return;
        }
        if (BydTts.speak(App.ctx(), text)) {
            lastPath = "小迪·" + BydTts.lastRoute();
            armTtsIdle();
            return;
        }
        lastPath = "标准 TTS";
        speakSystem(text);
    }

    /** 只走小迪私有通道（relay），用于「语音」诊断逐条验证 */
    static boolean speakPrivate(String text) {
        boolean ok = BydTts.speakAidlOnly(App.ctx(), text);
        lastPath = ok ? ("小迪·" + BydTts.lastRoute()) : "relay 不可用";
        if (ok) {
            armTtsIdle();
        }
        return ok;
    }

    /** 只走底包的 MAP_TTS 广播（root 发），用于「语音」诊断逐条验证 */
    static boolean speakBroadcastOnly(String text) {
        boolean ok = BydTts.speakBroadcast(App.ctx(), text);
        lastPath = ok ? "小迪·广播（MAP_TTS）" : "广播通道不可用";
        if (ok) {
            armTtsIdle();
        }
        return ok;
    }

    /** 只走标准 TTS（会自动挑车上的 BYD / 思必驰引擎） */
    static boolean speakStdOnly(String text) {
        lastPath = "标准 TTS";
        speakSystem(text);
        return ttsReady || pendingText != null;
    }

    /** 引擎清单缓存：查 PMS 是 binder 调用，别每次渲染都查 */
    private static String[] enginesCache;

    /** 车上所有标准 TTS 引擎的包名（查 TTS_SERVICE，不用先建实例） */
    static String[] ttsEngines() {
        if (enginesCache != null) {
            return enginesCache;
        }
        Context c = App.ctx();
        if (c == null) {
            return new String[0];
        }
        java.util.List<String> out = new java.util.ArrayList<String>();
        try {
            Intent probe = new Intent("android.intent.action.TTS_SERVICE");
            List<ResolveInfo> ris = c.getPackageManager().queryIntentServices(probe, 0);
            if (ris != null) {
                for (ResolveInfo ri : ris) {
                    if (ri.serviceInfo == null || ri.serviceInfo.packageName == null) {
                        continue;
                    }
                    String p = ri.serviceInfo.packageName;
                    if (!out.contains(p)) {
                        out.add(p);
                    }
                }
            }
        } catch (Throwable t) {
            DpadAvcService.logStatic("列 TTS 引擎失败: " + t);
        }
        enginesCache = out.toArray(new String[0]);
        return enginesCache;
    }

    /**
     * 挑最像「小迪」的标准引擎：优先 autovoice / aispeech（思必驰就是小迪的语音供应商），
     * 其次任何带 byd 的包。挑不到就返回 null（用系统默认引擎）。
     */
    private static String pickTtsEngine() {
        String[] all = ttsEngines();
        String byd = null;
        for (String p : all) {
            String s = p.toLowerCase(Locale.US);
            if (s.contains("autovoice") || s.contains("aispeech")) {
                return p;
            }
            if (byd == null && s.contains("byd")) {
                byd = p;
            }
        }
        return byd;
    }

    /** 语音通道体检：给「通道验证 → 语音」和日志用 */
    static String ttsReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("小迪 AIDL 通道 ").append(BydTts.ready() ? "可用" : "不可用");
        sb.append("（").append(BydTts.state()).append("）\n");
        sb.append("底包广播 com.byd.autovoice.MAP_TTS：")
                .append(BydTts.broadcastState()).append('\n');
        sb.append("标准引擎 ").append(ttsEnginePkg == null ? "系统默认" : ttsEnginePkg);
        sb.append(" ｜ 就绪=").append(ttsReady).append('\n');
        String[] all = ttsEngines();
        sb.append("车上 TTS 引擎：");
        if (all.length == 0) {
            sb.append("未发现");
        } else {
            for (int i = 0; i < all.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(all[i]);
            }
        }
        if (lastPath.length() > 0) {
            sb.append("\n上次走：").append(lastPath);
        }
        return sb.toString();
    }

    /**
     * 预热标准 TTS（不播报）：开机就把引擎准备好，并在日志里登记「车上有哪些 TTS 引擎、
     * 选中的是哪个」——排查「小迪不响」时第一眼就能看出是通道问题还是引擎缺失。
     */
    static void prewarmStdTts() {
        if (tts != null || ttsBroken || App.ctx() == null) {
            return;
        }
        if (ttsEnginePkg == null) {
            ttsEnginePkg = pickTtsEngine();
        }
        final String eng = ttsEnginePkg;
        DpadAvcService.logStatic("标准 TTS 引擎清单: "
                + java.util.Arrays.toString(ttsEngines())
                + " / 选中: " + (eng == null ? "系统默认" : eng));
        try {
            tts = new TextToSpeech(App.ctx(), new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    DpadAvcService.logStatic("标准 TTS 预热 status=" + status
                            + " engine=" + (eng == null ? "默认" : eng));
                    if (!ttsReady) {
                        try {
                            tts.shutdown();
                        } catch (Throwable ignored) {
                        }
                        tts = null;
                        if (eng != null) {
                            ttsEnginePkg = null;   // 下次退回系统默认引擎
                        } else {
                            ttsBroken = true;
                        }
                        return;
                    }
                    try {
                        tts.setLanguage(Locale.CHINA);
                    } catch (Throwable ignored) {
                    }
                }
            }, eng);
        } catch (Throwable t) {
            DpadAvcService.logStatic("标准 TTS 预热失败: " + t);
        }
    }

    /** 系统 TTS：init 是异步的，先把要说的话存着，就绪后再念，不再直接丢掉 */
    private static void speakSystem(final String text) {
        try {
            if (tts == null && ttsBroken) {
                DpadAvcService.toast(text);
                return;
            }
            if (tts == null) {
                pendingText = text;
                if (ttsEnginePkg == null) {
                    ttsEnginePkg = pickTtsEngine();
                    DpadAvcService.logStatic("标准 TTS 选择引擎: "
                            + (ttsEnginePkg == null ? "系统默认" : ttsEnginePkg));
                }
                final String engineForThisTry = ttsEnginePkg;
                tts = new TextToSpeech(App.ctx(), new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        ttsReady = status == TextToSpeech.SUCCESS;
                        DpadAvcService.logStatic("TTS init status=" + status + " ready=" + ttsReady
                                + " engine=" + (engineForThisTry == null ? "默认" : engineForThisTry));
                        String p = pendingText;
                        pendingText = null;
                        if (!ttsReady) {
                            if (engineForThisTry != null) {
                                // 指定的 BYD 引擎初始化失败 → 退回系统默认引擎再试一次
                                DpadAvcService.logStatic("指定引擎不可用，退回系统默认");
                                try {
                                    tts.shutdown();
                                } catch (Throwable ignored) {
                                }
                                tts = null;
                                ttsEnginePkg = null;
                                if (p != null) {
                                    speakSystem(p);
                                }
                                return;
                            }
                            ttsBroken = true;
                            DpadAvcService.logStatic("TTS 引擎不可用，播报降级为提示");
                            if (p != null) {
                                DpadAvcService.toast(p);
                            }
                            return;
                        }
                        try {
                            tts.setLanguage(Locale.CHINA);
                        } catch (Throwable ignored) {
                        }
                        if (p != null) {
                            try {
                                tts.speak(p, TextToSpeech.QUEUE_ADD, null, "dpadavc");
                                armTtsIdle();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }, engineForThisTry);
                return;
            }
            if (ttsReady) {
                tts.speak(text, TextToSpeech.QUEUE_ADD, null, "dpadavc");
                armTtsIdle();
            } else {
                pendingText = text;
            }
        } catch (Throwable t) {
            DpadAvcService.toast(text);
        }
    }

    private static void armTtsIdle() {
        TTS_HANDLER.removeCallbacks(TTS_IDLE);
        TTS_HANDLER.postDelayed(TTS_IDLE, TTS_IDLE_MS);
    }

    private static final long TTS_IDLE_MS = 20000L;
    private static final android.os.Handler TTS_HANDLER =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable TTS_IDLE = new Runnable() {
        @Override
        public void run() {
            releaseTts();
        }
    };

    /** 释放 TTS 引擎句柄，不再长期绑定车机语音引擎 */
    static void releaseTts() {
        if (tts == null) {
            return;
        }
        try {
            tts.stop();
            tts.shutdown();
        } catch (Throwable ignored) {
        }
        tts = null;
        ttsReady = false;
        ttsBroken = false;
        DpadAvcService.logStatic("TTS 空闲释放");
    }

    static void openUri(String uri) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            App.ctx().startActivity(it);
        } catch (Throwable t) {
            DpadAvcService.logStatic("openUri " + uri + " failed: " + t);
        }
    }

    /** 高德车机版导航：arg 形如 "lat,lon" 或 "lon,lat"（逗号分隔） */
    static void amapNavi(String arg) {
        String[] p = arg.split("[,，\\s]+");
        if (p.length < 2) {
            DpadAvcService.toast("需要坐标：纬度,经度");
            return;
        }
        String uri = "androidamap://navi?sourceApplication=dpadavc&lat=" + p[0]
                + "&lon=" + p[1] + "&dev=0&style=2";
        openUri(uri);
    }

    static void shell(final String cmd) {
        Actions.Shell.run(cmd);
    }

    static void toast(String s) {
        DpadAvcService.toast(s);
    }
}
