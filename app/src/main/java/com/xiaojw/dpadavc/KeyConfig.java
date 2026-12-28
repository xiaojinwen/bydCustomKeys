package com.xiaojw.dpadavc;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 按键配置：一个按键（keycode）对应单击 / 双击 / 长按三条动作，外加生效条件。
 * 动作串编码为 "type:payload"，空串表示未设置，特殊值见 {@link Actions}。
 */
public final class KeyConfig {

    public static final String COND_ANY = "any";
    public static final String COND_AVC = "avc";
    /** 仅在指定应用前台时生效，应用列表见 Rule.pkgs */
    public static final String COND_PKG = "pkg";

    /**
     * 配置格式版本。导入时用它挡住「来自更新版本模块」的文件。
     *
     * <p>v6：备份文件新增 {@code cmdsets}（命名指令集），修掉「导出备份不含指令集、
     * 换车后指令集全变不存在」的问题。v6 之前的文件照旧能导入。
     */
    public static final int API = 6;
    /** 导出文件的格式标识，防止把别的 App 的 json 当配置导入 */
    public static final String FORMAT = "dpadavc-keys";

    /** 键值级：Hardware key 长按会额外上报一个 LP 键值，见 {@link Keys#baseOfLp(int)} */

    public boolean enabled = true;
    public int doubleMs = 280;
    public int longMs = 460;

    /** 内置功能：360 影像界面里用方向键切视角（不需要任何配置，可关闭） */
    public boolean avcDefault = true;
    /**
     * 内置功能：360 影像界面里，方向盘中间键切 2D / 3D 模式（可关闭）。
     * 关掉后中间键回到「播放/暂停」（midPlay 打开时）。
     */
    public boolean avcMid3d = true;
    /** 内置功能：空调界面里用方向键调温度/风量（不需要任何配置，可关闭） */
    public boolean acKnob = true;
    /** 执行后语音播报调节/切换结果（走车机系统 TTS，即小迪语音引擎；默认关） */
    public boolean speakOn = false;
    /** 内置功能：方向盘中间键（原静音）改为播放/暂停（可关闭） */
    public boolean midPlay = true;
    /**
     * 中间键键值：出厂 293（APP_SWITCH，多数车型方向盘中间键），
     * 老车机为静音键 113/164，三者互为别名，可用「学习中间键」换成这台车的实际键值
     */
    public int midKey = 293;

    public final LinkedHashMap<Integer, Rule> rules = new LinkedHashMap<Integer, Rule>();

    public static final class Rule {
        public int code;
        public String name = "";
        public String single = "";
        public String dbl = "";
        public String lng = "";
        public String cond = COND_ANY;
        /** cond == COND_PKG 时的生效应用包名列表；空列表视为不限应用 */
        public final java.util.ArrayList<String> pkgs = new java.util.ArrayList<String>();
        /**
         * 单击立即触发：不等双击间隔。中间键默认就是这种模式（要的就是静音零延迟），
         * 其余键可在编辑页单独打开。
         */
        public boolean fast = false;
        /** 这条映射是否启用；关掉后等同没配过，键回到原车功能（配置本身保留） */
        public boolean enabled = true;

        public Rule(int code) {
            this.code = code;
        }

        public Rule copy() {
            Rule r = new Rule(code);
            r.name = name;
            r.single = single;
            r.dbl = dbl;
            r.lng = lng;
            r.cond = cond;
            r.fast = fast;
            r.enabled = enabled;
            r.pkgs.addAll(pkgs);
            return r;
        }

        /** 三条动作全空 = 没有真正接管该键，保持系统原功能 */
        public boolean claimed() {
            return filled(single) || filled(dbl) || filled(lng);
        }
    }

    public static boolean filled(String s) {
        return s != null && s.length() > 0;
    }

    public Rule rule(int code) {
        return rules.get(Integer.valueOf(code));
    }

    public Rule ensure(int code) {
        Integer k = Integer.valueOf(code);
        Rule r = rules.get(k);
        if (r == null) {
            r = new Rule(code);
            r.name = Keys.nameOf(code);
            // 中间键默认「单击立即触发」（静音零延迟），其它键默认等双击
            r.fast = Keys.isMidCode(code);
            rules.put(k, r);
        }
        return r;
    }

    public List<Rule> orderedRules() {
        return new ArrayList<Rule>(rules.values());
    }

    // ---------------- 持久化 ----------------

    private static final String FILE = "keys.json";

    private static File fileOf(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    private static KeyConfig cache;
    private static long cacheStamp = -1L;

    /** 带 mtime 缓存：无障碍服务每个按键事件调用一次，命中缓存几乎零开销 */
    public static synchronized KeyConfig load(Context c) {
        File f = fileOf(c);
        long stamp = f.exists() ? f.lastModified() : 0L;
        if (cache != null && stamp == cacheStamp) {
            return cache;
        }
        KeyConfig cfg = null;
        if (f.exists()) {
            try {
                cfg = fromJson(readAll(f));
            } catch (Throwable t) {
                DpadAvcService.logStatic("config parse failed: " + t);
            }
        }
        if (cfg == null) {
            cfg = new KeyConfig();
        }
        cache = cfg;
        cacheStamp = stamp;
        return cfg;
    }

    public static synchronized void save(Context c, KeyConfig cfg) {
        File f = fileOf(c);
        try {
            FileOutputStream out = new FileOutputStream(f, false);
            out.write(cfg.toJson().getBytes("UTF-8"));
            out.flush();
            out.close();
            cache = cfg;
            cacheStamp = f.lastModified();
            DpadAvcService.logStatic("config saved, keys=" + cfg.rules.size());
        } catch (Throwable t) {
            DpadAvcService.logStatic("config save failed: " + t);
        }
    }

    public static synchronized void forget() {
        cache = null;
        cacheStamp = -1L;
    }

    /** 一次性读完：单次 read 不保证读满，配置大了会截断 */
    static String readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    public String toJson() {
        return toJsonObject().toString();
    }

    public JSONObject toJsonObject() {
        JSONObject root = new JSONObject();
        JSONArray arr = new JSONArray();
        try {
            root.put("version", API);
            root.put("enabled", enabled);
            root.put("doubleMs", doubleMs);
            root.put("longMs", longMs);
            root.put("avcDefault", avcDefault);
            root.put("avcMid3d", avcMid3d);
            root.put("acKnob", acKnob);
            root.put("speakOn", speakOn);
            root.put("midPlay", midPlay);
            root.put("midKey", midKey);
            for (Rule r : rules.values()) {
                JSONObject o = new JSONObject();
                o.put("code", r.code);
                o.put("name", r.name == null ? "" : r.name);
                o.put("single", r.single == null ? "" : r.single);
                o.put("dbl", r.dbl == null ? "" : r.dbl);
                o.put("lng", r.lng == null ? "" : r.lng);
                o.put("cond", r.cond == null ? COND_ANY : r.cond);
                // 始终写 fast：中间键默认 true，用户关掉后必须能持久化成 false
                o.put("fast", r.fast);
                if (!r.enabled) {
                    o.put("off", true);
                }
                if (r.pkgs != null && !r.pkgs.isEmpty()) {
                    o.put("pkgs", new org.json.JSONArray(r.pkgs));
                }
                arr.put(o);
            }
            root.put("keys", arr);
        } catch (Throwable ignored) {
        }
        return root;
    }

    public static KeyConfig fromJson(String s) {
        KeyConfig cfg = new KeyConfig();
        if (s == null || s.trim().length() == 0) {
            return cfg;
        }
        try {
            readBody(new JSONObject(s), cfg, null);
        } catch (Throwable t) {
            DpadAvcService.logStatic("config json broken: " + t);
        }
        return cfg;
    }

    /** 动作串上限：手改文件时塞进超长内容会让日志和界面都很难看 */
    static final int MAX_ACTION = 4000;

    private static String act(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > MAX_ACTION ? s.substring(0, MAX_ACTION) : s;
    }

    /**
     * 解析一份配置本体（keys.json 的内容）。
     *
     * @param stat 非空时回填 [0]=有效按键数 [1]=丢弃条数
     */
    private static void readBody(JSONObject root, KeyConfig cfg, int[] stat) {
        cfg.enabled = root.optBoolean("enabled", true);
        cfg.doubleMs = clamp(root.optInt("doubleMs", 280), 120, 800);
        cfg.longMs = clamp(root.optInt("longMs", 460), 200, 2000);
        // 老版本没有这三个字段，缺省即「内置功能全开」，与 v2.6 行为一致
        cfg.avcDefault = root.optBoolean("avcDefault", true);
        cfg.avcMid3d = root.optBoolean("avcMid3d", true);
        cfg.acKnob = root.optBoolean("acKnob", true);
        cfg.speakOn = root.optBoolean("speakOn", false);
        cfg.midPlay = root.optBoolean("midPlay", true);
        cfg.midKey = clamp(root.optInt("midKey", 293), 1, 400);
        int bad = 0;
        JSONArray arr = root.optJSONArray("keys");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    bad++;
                    continue;
                }
                int code = o.optInt("code", 0);
                if (code <= 0 || code > 400) {
                    bad++;
                    continue;
                }
                Rule r = new Rule(code);
                r.name = o.optString("name", "");
                if (r.name.length() == 0) {
                    r.name = Keys.nameOf(code);
                } else if (r.name.length() > 60) {
                    r.name = r.name.substring(0, 60);
                }
                r.single = act(o.optString("single", ""));
                r.dbl = act(o.optString("dbl", ""));
                r.lng = act(o.optString("lng", ""));
                String cond = o.optString("cond", COND_ANY);
                r.cond = COND_AVC.equals(cond) ? COND_AVC : (COND_PKG.equals(cond) ? COND_PKG : COND_ANY);
                // 老配置没有 fast 字段：中间键按默认打开（保住静音零延迟），其它键默认关
                r.fast = o.has("fast") ? o.optBoolean("fast", false) : Keys.isMidCode(code);
                r.enabled = !o.optBoolean("off", false);
                r.pkgs.clear();
                org.json.JSONArray pa = o.optJSONArray("pkgs");
                if (pa != null) {
                    for (int j = 0; j < pa.length(); j++) {
                        String p = pa.optString(j, "");
                        if (p.length() > 0 && p.length() <= 128 && !r.pkgs.contains(p)) {
                            r.pkgs.add(p);
                        }
                    }
                }
                cfg.rules.put(Integer.valueOf(code), r);
            }
        }
        if (stat != null) {
            stat[0] = cfg.rules.size();
            stat[1] = bad;
        }
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    // ---------------- 导入 / 导出 ----------------

    /**
     * 导出成一个自描述的文件：外层写了格式、格式版本、App 版本和导出时间，
     * 内层 config 仍是 keys.json 原来的内容，这样导入时既能校验，也不影响老文件。
     */
    public static String exportJson(Context c, KeyConfig cfg) {
        JSONObject root = new JSONObject();
        try {
            root.put("format", FORMAT);
            root.put("schema", API);
            root.put("appVersion", App.versionName(c));
            root.put("versionCode", App.versionCode(c));
            root.put("exportedAt", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()));
            root.put("keyCount", cfg.rules.size());
            // 指令集必须一起打包：备份里只有「指令集:名字」指针、没有指令集本体的话，
            // 换车/重装导入后每条引用都会变成「指令集不存在」。
            JSONArray sets = CmdBook.toJsonArray(c);
            root.put("cmdsets", sets);
            root.put("cmdSetCount", sets.length());
            root.put("config", cfg.toJsonObject());
        } catch (Throwable t) {
            DpadAvcService.logStatic("export json failed: " + t);
        }
        return root.toString();
    }

    /** 导入结果：ok() 为假时只看 error；warn 非空表示能导但要让用户知道 */
    public static final class Imported {
        public final KeyConfig cfg = new KeyConfig();
        /** 备份里带的命名指令集（v6+）；老文件为空 */
        public final List<CmdBook.Set> cmdSets = new ArrayList<CmdBook.Set>();
        public int schema;
        public int count;
        public int skipped;
        public String appVersion = "";
        public String warn = "";
        public String error = "";

        public boolean ok() {
            return error.length() == 0;
        }
    }

    public static Imported parseImport(String text) {
        Imported r = new Imported();
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (Throwable t) {
            r.error = "不是有效的 JSON 文件";
            return r;
        }

        JSONObject body;
        int schema;
        boolean hasSets = false;
        if (FORMAT.equals(root.optString("format", ""))) {
            JSONObject inner = root.optJSONObject("config");
            if (inner == null) {
                r.error = "文件里没有配置内容（缺少 config）";
                return r;
            }
            body = inner;
            r.appVersion = root.optString("appVersion", "");
            schema = root.optInt("schema", 0);
            if (schema <= 0) {
                schema = body.optInt("version", API);
            }
            // v6 起备份里带指令集；老文件没有这个字段，导入后按「本机指令集不动」处理
            if (root.has("cmdsets")) {
                hasSets = true;
                r.cmdSets.addAll(CmdBook.parseJsonArray(root.optJSONArray("cmdsets")));
            }
        } else if (root.optJSONArray("keys") != null) {
            // 直接从 /data 里拷出来的 keys.json，老用户会这么干
            body = root;
            schema = body.optInt("version", 1);
            r.warn = "这是未包装的旧配置文件，已按兼容模式读取";
        } else if (root.opt("format") != null || root.optJSONObject("config") != null) {
            r.error = "这不是按键助手的配置文件";
            return r;
        } else {
            r.error = "文件里没有按键配置（缺少 keys）";
            return r;
        }

        if (schema > API) {
            r.error = "配置格式 v" + schema + " 比当前 App（v" + API + "）新，请先升级模块再导入";
            return r;
        }
        if (schema < 1) {
            schema = 1;
        }
        r.schema = schema;
        int[] stat = new int[2];
        try {
            readBody(body, r.cfg, stat);
        } catch (Throwable t) {
            r.error = "配置内容损坏：" + t;
            return r;
        }
        r.count = stat[0];
        r.skipped = stat[1];
        if (r.count == 0 && r.skipped == 0 && r.cmdSets.isEmpty()) {
            r.error = "文件里一条按键配置也没有";
            return r;
        }
        if (!hasSets) {
            String extra = "这个备份不含指令集（来自更早的版本），导入只会恢复按键；"
                    + "指令集保持本机现状。";
            r.warn = r.warn.length() == 0 ? extra : (r.warn + "；" + extra);
        }
        return r;
    }

    /** 把另一份配置合并进来：同键位用后者覆盖，其余保留 */
    public void mergeFrom(KeyConfig other) {
        for (Rule r : other.rules.values()) {
            rules.put(Integer.valueOf(r.code), r.copy());
        }
    }
}
