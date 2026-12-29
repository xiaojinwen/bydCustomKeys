package com.xiaojw.dpadavc;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** 命名指令集：一个名字挂一串指令，可被其它指令引用 */
public final class CmdBook {

    public static final class Set {
        public String name;
        public String body;

        public Set(String name, String body) {
            this.name = name;
            this.body = body;
        }
    }

    private static File fileOf(Context c) {
        return new File(c.getFilesDir(), "cmdsets.json");
    }

    public static synchronized List<Set> load(Context c) {
        // 按文件 mtime 缓存：这个函数被 Compose 页面直接调用（指令列表/选择指令集/动作选择器），
        // 以前每次重组都读一遍 json，滚动时白花 IO。
        File f0 = fileOf(c);
        long stamp = f0.exists() ? f0.lastModified() : 0L;
        if (cache != null && stamp == cacheStamp) {
            return cache;
        }
        List<Set> out = new ArrayList<Set>();
        try {
            File f = fileOf(c);
            if (!f.exists()) {
                cache = out;
                cacheStamp = stamp;
                return out;
            }
            String s = KeyConfig.readAll(f);
            // 极简解析：[{"name":"..","body":".."}]
            int i = 0;
            while (true) {
                int n = s.indexOf("\"name\"", i);
                if (n < 0) {
                    break;
                }
                String name = strVal(s, n);
                int b = s.indexOf("\"body\"", n);
                if (b < 0) {
                    break;
                }
                String body = strVal(s, b);
                if (name != null) {
                    out.add(new Set(name, body == null ? "" : body));
                }
                i = b + 6;
            }
        } catch (Throwable ignored) {
        }
        cache = out;
        cacheStamp = stamp;
        return out;
    }

    private static List<Set> cache;
    private static long cacheStamp = -1L;

    private static String strVal(String s, int from) {
        int c = s.indexOf(':', from);
        if (c < 0) {
            return null;
        }
        int q1 = s.indexOf('"', c);
        if (q1 < 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = q1 + 1; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                if (e == 'n') {
                    sb.append('\n');
                } else if (e == 't') {
                    sb.append('\t');
                } else {
                    sb.append(e);
                }
            } else if (ch == '"') {
                break;
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    public static synchronized void save(Context c, List<Set> sets) {
        StringBuilder sb = new StringBuilder("{\"version\":1,\"sets\":[");
        for (int i = 0; i < sets.size(); i++) {
            Set s = sets.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":\"").append(esc(s.name))
                    .append("\",\"body\":\"").append(esc(s.body)).append("\"}");
        }
        sb.append("]}");
        try {
            File f = fileOf(c);
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
            cache = null;       // 让下一次 load 重新读（mtime 也可能因精度不变）
            cacheStamp = -1L;
        } catch (Throwable ignored) {
        }
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "");
    }

    /** 按名字取指令串，找不到返回 null */
    public static String body(Context c, String name) {
        if (name == null) {
            return null;
        }
        String q = name.trim();
        for (Set s : load(c)) {
            if (q.equals(s.name)) {
                return s.body;
            }
        }
        return null;
    }

    // ---------------- 备份导出 / 导入 ----------------
    // 以前导出的备份只带按键映射，指令集留在本机 cmdsets.json 里，
    // 换车/重装后那些「指令集:名字」全变成「指令集不存在」。这几个方法给备份用。

    /** 把本机指令集转成 [{name, body}] 数组（导出用） */
    public static org.json.JSONArray toJsonArray(Context c) {
        org.json.JSONArray arr = new org.json.JSONArray();
        for (Set s : load(c)) {
            if (s.name == null || s.name.length() == 0) {
                continue;
            }
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("name", s.name);
                o.put("body", s.body == null ? "" : s.body);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr;
    }

    /** 解析备份里的指令集数组；坏条目跳过，不抛 */
    public static List<Set> parseJsonArray(org.json.JSONArray arr) {
        List<Set> out = new ArrayList<Set>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String name = o.optString("name", "").trim();
            if (name.length() == 0 || name.length() > 80) {
                continue;
            }
            String body = o.optString("body", "");
            if (body.length() > KeyConfig.MAX_ACTION) {
                body = body.substring(0, KeyConfig.MAX_ACTION);
            }
            out.add(new Set(name, body));
        }
        return out;
    }

    /** 合并：同名指令集用 incoming 覆盖，其余保留 */
    public static List<Set> merge(List<Set> base, List<Set> incoming) {
        List<Set> out = new ArrayList<Set>(base);
        for (Set s : incoming) {
            boolean replaced = false;
            for (int i = 0; i < out.size(); i++) {
                if (out.get(i).name.equals(s.name)) {
                    out.set(i, s);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                out.add(s);
            }
        }
        return out;
    }
}
