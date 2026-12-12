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
        List<Set> out = new ArrayList<Set>();
        try {
            File f = fileOf(c);
            if (!f.exists()) {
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
        return out;
    }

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
}
