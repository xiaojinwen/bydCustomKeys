package com.xiaojw.dpadavc;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.util.HashMap;

/** 全局上下文 + 应用名缓存（动作摘要、应用选择器共用） */
public final class App extends Application {

    private static Context sCtx;
    private static final HashMap<String, String> LABELS = new HashMap<String, String>();

    /** 跟随系统 / 强制浅色 / 强制深色 */
    static final int THEME_SYSTEM = 0;
    static final int THEME_LIGHT = 1;
    static final int THEME_DARK = 2;

    private static final String SP = "dpadavc-prefs";
    private static final String KEY_THEME = "theme";

    @Override
    public void onCreate() {
        super.onCreate();
        sCtx = this;
        // TTS 转发进程只负责连语音引擎，不碰车控/主题：少初始化一次，日志也干净
        if (TtsRelay.PROCESS_NAME.equals(processName())) {
            return;
        }
        BydCar.init(this);
        // 进程一起来就定好配色，服务端弹出的 Toast 不会和界面主题打架
        Ui.apply(darkNow(this));
    }

    /** 当前进程名（relay 进程靠它识别自己） */
    static String processName() {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline");
            byte[] buf = new byte[128];
            int n = in.read(buf);
            in.close();
            int end = 0;
            while (end < n && buf[end] != 0) {
                end++;
            }
            return new String(buf, 0, end, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    static int themeMode(Context c) {
        return prefs(c).getInt(KEY_THEME, THEME_SYSTEM);
    }

    static void setThemeMode(Context c, int mode) {
        prefs(c).edit().putInt(KEY_THEME, mode).apply();
    }

    /**
     * 车机日夜模式的候选设置键。比亚迪 DiLink 各车型命名不统一，也不一定把日夜
     * 写进 AOSP 的 uiMode，所以按「私有键 → BYD SDK → ui_night_mode → uiMode」
     * 的顺序找信号，命中哪个都算数。
     */
    static final String[] NIGHT_KEYS = {
            "byd_day_night_mode", "byd_daynight_mode", "byd_day_night",
            "byd_night_mode", "day_night_mode", "night_mode",
            "byd_ui_night_mode", "byd_theme_mode", "byd_display_night_mode",
    };

    /** 上一次判定用的信号来源，界面和探测页都显示它，真车上好确认走的哪条 */
    private static String nightSource = "未判定";

    /** 私有键扫描结果缓存（key -> 值），避免每次重建界面都遍历一遍设置库 */
    private static final HashMap<String, String> NIGHT_KEYS_CACHE = new HashMap<String, String>();
    private static long nightScanAt = 0L;

    /** 最近一次判定用的信号来源（界面上显示，方便真车确认走的哪条） */
    static String nightSource() {
        return nightSource;
    }

    /** 读一个系统设置；没有这个键就返回 null */
    static String setting(Context c, String key) {
        try {
            return android.provider.Settings.System.getString(c.getContentResolver(), key);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 车机设置全表。{@code Settings.System.getAll} 是 @hide，只能反射；
     * 拿不到（非系统应用 / 被隐藏 API 拦）就返回 null，由调用方只用候选键。
     */
    private static java.util.Map<String, String> allSettings(Context c) {
        try {
            java.lang.reflect.Method m = android.provider.Settings.System.class
                    .getMethod("getAll", android.content.ContentResolver.class);
            Object r = m.invoke(null, c.getContentResolver());
            if (r instanceof java.util.Map) {
                @SuppressWarnings("unchecked")
                java.util.Map<String, String> map = (java.util.Map<String, String>) r;
                return map;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 扫一遍 Settings.System，收集候选键和名字里带 night / daynight 的键。
     * 结果缓存 30 秒：日夜切换很慢，重建界面却可能一秒好几次。
     */
    /** 车机设置变了就把缓存作废，别让新写入的日夜键等 30 秒才生效 */
    static void dropNightCache() {
        nightScanAt = 0L;
        NIGHT_KEYS_CACHE.clear();
    }

    static HashMap<String, String> nightKeys(Context c) {
        long now = System.currentTimeMillis();
        boolean warm = !NIGHT_KEYS_CACHE.isEmpty() && now - nightScanAt < 30000L;
        // 候选键每次都重读（就几次 getString，很便宜），只有全表扫描走缓存
        for (String k : NIGHT_KEYS) {
            String v = setting(c, k);
            if (v != null) {
                NIGHT_KEYS_CACHE.put(k, v);
            }
        }
        if (warm) {
            return NIGHT_KEYS_CACHE;
        }
        java.util.Map<String, String> all = allSettings(c);
        if (all != null) {
            for (java.util.Map.Entry<String, String> e : all.entrySet()) {
                String k = e.getKey();
                if (k == null) {
                    continue;
                }
                String low = k.toLowerCase();
                if (low.contains("night") || low.contains("daynight")) {
                    NIGHT_KEYS_CACHE.put(k, e.getValue());
                }
            }
        }
        nightScanAt = now;
        return NIGHT_KEYS_CACHE;
    }

    private static int asInt(String v) {
        if (v == null) {
            return -1;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            String s = v.trim().toLowerCase();
            if ("true".equals(s) || "yes".equals(s) || "on".equals(s) || "night".equals(s)) {
                return 1;
            }
            if ("false".equals(s) || "no".equals(s) || "off".equals(s) || "day".equals(s)) {
                return 0;
            }
            return -1;
        }
    }

    /**
     * 跟随系统时判定车机现在是不是夜间。
     *
     * @return TRUE / FALSE，读不到任何信号时返回 null（由调用方兜底）
     */
    static Boolean systemNight(Context c) {
        // 1) 车机私有设置键：只采信 0 / 1，其它值（比如 2=自动）不猜，继续往下找
        java.util.HashMap<String, String> m = nightKeys(c);
        for (String k : NIGHT_KEYS) {
            String v = m.get(k);
            int n = asInt(v);
            if (n == 0 || n == 1) {
                nightSource = "车机设置 " + k + "=" + n;
                return n == 1;
            }
        }
        // 候选键都没命中时，用扫到的其它 night 键，按名字排序保证每次判定一致
        java.util.ArrayList<String> rest = new java.util.ArrayList<String>();
        for (String k : m.keySet()) {
            rest.add(k);
        }
        java.util.Collections.sort(rest);
        for (String k : rest) {
            int n = asInt(m.get(k));
            if (n == 0 || n == 1) {
                nightSource = "车机设置 " + k + "=" + n;
                return n == 1;
            }
        }
        // 2) BYD SDK：部分车型把日夜模式放在 BYDAutoSettingDevice 的 getter 上
        int byd = BydCar.nightMode();
        if (byd == 0 || byd == 1) {
            nightSource = "BYD SDK " + (BydCar.nightMethod().length() > 0
                    ? BydCar.nightMethod() : "日夜模式");
            return byd == 1;
        }
        // 3) AOSP 的深色主题开关（cmd uimode night yes 写的就是它）
        try {
            int ui = android.provider.Settings.Secure.getInt(c.getContentResolver(),
                    "ui_night_mode", -1);
            if (ui == 1 || ui == 2) {
                nightSource = "系统 ui_night_mode=" + ui;
                return ui == 2;
            }
        } catch (Throwable ignored) {
        }
        // 4) 最后才看 Configuration，很多车机这个值常年不动
        try {
            int ui = c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            int v = ui == android.content.res.Configuration.UI_MODE_NIGHT_YES ? 1 : 0;
            nightSource = "系统 uiMode=" + (v == 1 ? "夜间" : "日间");
            return v == 1;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当前应该用深色吗：手动优先，跟随系统时按 {@link #systemNight(Context)} 判定 */
    static boolean darkNow(Context c) {
        int mode = themeMode(c);
        if (mode == THEME_LIGHT) {
            nightSource = "手动浅色";
            return false;
        }
        if (mode == THEME_DARK) {
            nightSource = "手动深色";
            return true;
        }
        Boolean night = systemNight(c);
        if (night == null) {
            nightSource = "读不到日夜信号，默认深色";
            return true;
        }
        return night;
    }

    /** 探测页用：把日夜相关的所有信号列出来，真车上一眼看出走哪条 */
    static String nightProbeText(Context c) {
        StringBuilder sb = new StringBuilder("■ 日夜信号\n");
        sb.append("  当前用的是：").append(nightSource)
                .append("（").append(Ui.dark ? "深色" : "浅色").append("）\n");
        try {
            int ui = c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            sb.append("  Configuration.uiMode = ")
                    .append(ui == android.content.res.Configuration.UI_MODE_NIGHT_YES
                            ? "夜" : "日/未指定").append('\n');
        } catch (Throwable t) {
            sb.append("  Configuration.uiMode 读取失败\n");
        }
        try {
            sb.append("  Settings.Secure ui_night_mode = ")
                    .append(android.provider.Settings.Secure.getInt(c.getContentResolver(),
                            "ui_night_mode", -1)).append('\n');
        } catch (Throwable ignored) {
        }
        java.util.HashMap<String, String> m = nightKeys(c);
        if (m.isEmpty()) {
            sb.append("  车机设置里没有 night / daynight 相关键\n");
        } else {
            java.util.ArrayList<String> ks = new java.util.ArrayList<String>(m.keySet());
            java.util.Collections.sort(ks);
            sb.append("  车机设置命中的键 ").append(ks.size()).append(" 个：\n");
            for (String k : ks) {
                sb.append("    ").append(k).append(" = ").append(m.get(k)).append('\n');
            }
        }
        sb.append("  BYD SDK 日夜接口：").append(BydCar.nightMethod().length() > 0
                ? BydCar.nightMethod() + " = " + BydCar.nightMode() : "未找到");
        return sb.toString();
    }

    public static Context ctx() {
        return sCtx;
    }

    /** 版本号统一从清单读，界面标题和导出文件都走这里 */
    public static String versionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    public static int versionCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String labelOf(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return null;
        }
        String cached = LABELS.get(pkg);
        if (cached != null) {
            return cached;
        }
        String label = pkg;
        try {
            PackageManager pm = sCtx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) {
                label = cs.toString();
            }
        } catch (Throwable ignored) {
        }
        LABELS.put(pkg, label);
        return label;
    }
}
