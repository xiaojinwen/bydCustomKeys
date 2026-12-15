package com.xiaojw.dpadavc;

import android.content.Context;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 无障碍自授权。
 * 车机上的「无障碍设置」经常被 ROM 藏起来或点了没反应，所以这里除了跳设置页，
 * 还提供一条 root 通道：模块自带 su，直接把自己追加进 secure 设置即可，不用找人点开关。
 */
final class A11y {

    /** 无障碍组件全名：applicationId + 服务类（类路径仍是 com.xiaojw.dpadavc） */
    static final String COMP = "com.xiaojw.bydCustomKeys/com.xiaojw.dpadavc.DpadAvcService";
    private static final String PKG_PREFIX = "com.xiaojw.bydCustomKeys/";

    private A11y() {
    }

    /** 系统里已启用的无障碍服务列表；读不到返回空串 */
    static String enabledList(Context ctx) {
        try {
            String s = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 本模块是否已在系统列表里（不等于已连接，连没连上看服务实例） */
    static boolean selfEnabled(Context ctx) {
        return enabledList(ctx).contains(PKG_PREFIX);
    }

    /**
     * root 一键启用：读现有列表 → 追加上自己 → 写回 → 打开总开关。
     * 必须保留别的无障碍服务，否则用户之前开着的会被顶掉。
     *
     * @return null 表示成功；否则是给用户看的原因
     */
    static String enableByRoot() {
        String script = "c=$(settings get secure enabled_accessibility_services); "
                + "case \"$c\" in "
                + "*" + PKG_PREFIX + "*) ;; "
                + "*) if [ -z \"$c\" ] || [ \"$c\" = null ]; then c=" + COMP + "; "
                + "else c=\"$c:" + COMP + "\"; fi; "
                + "settings put secure enabled_accessibility_services \"$c\";; esac; "
                + "settings put secure accessibility_enabled 1; "
                + "settings get secure enabled_accessibility_services";
        String out = su(script);
        if (out == null) {
            return "拿不到 root（su 不可用或被拒绝）";
        }
        if (out.contains(PKG_PREFIX)) {
            return null;
        }
        return "系统没接受写入，请手动到无障碍设置里打钩";
    }

    /** su -c 同步执行（8 秒超时），返回合并后的输出；失败返回 null */
    private static String su(String script) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", script);
            pb.redirectErrorStream(true);
            p = pb.start();
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedReader r = new BufferedReader(
                                new InputStreamReader(proc.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = r.readLine()) != null) {
                            sb.append(line).append('\n');
                        }
                        r.close();
                    } catch (Throwable ignored) {
                    }
                }
            });
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
                DpadAvcService.logStatic("a11y: su 超时");
                return null;
            }
            reader.join(1500);
            return sb.toString();
        } catch (Throwable t) {
            DpadAvcService.logStatic("a11y: su 失败 " + t);
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }
}
