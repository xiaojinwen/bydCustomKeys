package com.xiaojw.dpadavc;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/**
 * 动作执行。动作串格式：type:payload
 *  none            拦截但不做事
 *  avc:3001        固定 360 视角
 *  avccycle:front  前视循环（前视2D <-> 前广角），rear 同理
 *  app:包名        启动应用
 *  act:包名/类名   启动指定界面
 *  bc:动作|键=整数 发送广播（可选带一个 int extra）
 *  g:back          全局动作
 *  key:24          注入按键（root）
 *  orig            重放本键原键值（root）
 *  sh:命令         root 执行命令
 *  url:地址        打开链接
 *  toast:文字      弹出提示
 *  cmd:指令串      指令引擎（支持 ▶ 串联、@ 双指令切换、指令集、延迟）
 */
public final class Actions {

    public static final String NONE = "none";

    private static int[] cycleIdx = {-1, -1}; // 0=front 1=rear，-1 表示下次从头开始

    public static void resetCycles() {
        cycleIdx[0] = -1;
        cycleIdx[1] = -1;
    }

    /** 只复位一路游标（切换方向时用，避免视角重复） */
    public static void resetCycle(boolean front) {
        cycleIdx[front ? 0 : 1] = -1;
    }

    /** 取前/后视角循环的下一个视角码，与「前视循环」动作共用同一游标 */
    public static int nextCycle(boolean front) {
        int[] group = front ? Keys.GROUP_FRONT : Keys.GROUP_REAR;
        int slot = front ? 0 : 1;
        cycleIdx[slot] = (cycleIdx[slot] + 1) % group.length;
        return group[cycleIdx[slot]];
    }

    public static String typeOf(String action) {
        if (action == null) {
            return "";
        }
        int i = action.indexOf(':');
        return i < 0 ? action : action.substring(0, i);
    }

    public static String argOf(String action) {
        if (action == null) {
            return "";
        }
        int i = action.indexOf(':');
        return i < 0 ? "" : action.substring(i + 1);
    }

    /** 人能读的摘要，用于列表与日志 */
    public static String label(String action) {
        if (!KeyConfig.filled(action)) {
            return "未设置（保持原功能）";
        }
        String type = typeOf(action);
        String arg = argOf(action);
        if (NONE.equals(type)) {
            return "拦截（无动作）";
        }
        if ("avc".equals(type)) {
            int code = toInt(arg, 0);
            for (Keys.View2 v : Keys.views()) {
                if (v.code == code) {
                    return "360视角·" + v.label;
                }
            }
            return "360视角·" + code;
        }
        if ("avccycle".equals(type)) {
            return "front".equals(arg) ? "360视角·前视循环" : "360视角·后视循环";
        }
        if ("app".equals(type)) {
            String n = App.labelOf(arg);
            return "启动应用·" + (n == null ? arg : n);
        }
        if ("act".equals(type)) {
            return "打开界面·" + arg;
        }
        if ("bc".equals(type)) {
            return "发送广播·" + arg;
        }
        if ("g".equals(type)) {
            return "系统·" + Keys.globalLabel(arg);
        }
        if ("key".equals(type)) {
            return "注入按键·" + Keys.nameOf(toInt(arg, 0));
        }
        if ("orig".equals(type)) {
            return "强制原车功能";
        }
        if ("sh".equals(type)) {
            return "执行命令·" + arg;
        }
        if ("url".equals(type)) {
            return "打开链接·" + arg;
        }
        if ("toast".equals(type)) {
            return "提示·" + arg;
        }
        if ("cmd".equals(type)) {
            String one = arg.replace("\n", "▶").replace("\r", "");
            String t = one.length() > 26 ? one.substring(0, 26) + "…" : one;
            return "指令·" + t;
        }
        return action;
    }

    public static void run(Context ctx, String action, int keyCode) {
        if (!KeyConfig.filled(action) || NONE.equals(action)) {
            return;
        }
        String type = typeOf(action);
        String arg = argOf(action);
        try {
            if ("avc".equals(type)) {
                int code = toInt(arg, 0);
                if (code > 0) {
                    DpadAvcService.sendAvc(code);
                }
            } else if ("avccycle".equals(type)) {
                DpadAvcService.sendAvc(nextCycle("front".equals(arg)));
            } else if ("app".equals(type)) {
                launchPackage(ctx, arg);
            } else if ("act".equals(type)) {
                launchComponent(ctx, arg);
            } else if ("bc".equals(type)) {
                sendBroadcast(ctx, arg);
            } else if ("g".equals(type)) {
                DpadAvcService.global(arg);
            } else if ("key".equals(type)) {
                Shell.key(toInt(arg, 0));
            } else if ("orig".equals(type)) {
                DpadAvcService.markReplay(keyCode);
                Shell.key(keyCode);
            } else if ("sh".equals(type)) {
                Shell.run(arg);
            } else if ("url".equals(type)) {
                Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(arg));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
            } else if ("toast".equals(type)) {
                DpadAvcService.toast(arg);
            } else if ("cmd".equals(type)) {
                Cmd.run(ctx, arg);
            }
            DpadAvcService.logStatic("run " + action + " (key " + keyCode + ")");
        } catch (Throwable t) {
            DpadAvcService.logStatic("run failed " + action + " : " + t);
        }
    }

    private static void launchPackage(Context ctx, String pkg) {
        if (!KeyConfig.filled(pkg)) {
            return;
        }
        Intent it = null;
        try {
            it = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        } catch (Throwable ignored) {
        }
        if (it == null) {
            Shell.run("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
            return;
        }
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(it);
        } catch (Throwable t) {
            DpadAvcService.logStatic("startActivity blocked, fallback am start: " + t);
            Shell.run("am start -n " + it.getComponent().flattenToString());
        }
    }

    private static void launchComponent(Context ctx, String comp) {
        String pkg = comp;
        String cls = "";
        int i = comp.indexOf('/');
        if (i > 0) {
            pkg = comp.substring(0, i);
            cls = comp.substring(i + 1);
        }
        Intent it = new Intent(Intent.ACTION_MAIN);
        it.addCategory(Intent.CATEGORY_LAUNCHER);
        it.setClassName(pkg, cls.startsWith(".") ? pkg + cls : cls);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(it);
        } catch (Throwable t) {
            Shell.run("am start -n " + comp);
        }
    }

    private static void sendBroadcast(Context ctx, String spec) {
        String action = spec;
        String extra = null;
        String value = null;
        int bar = spec.indexOf('|');
        if (bar > 0) {
            action = spec.substring(0, bar);
            String kv = spec.substring(bar + 1);
            int eq = kv.indexOf('=');
            if (eq > 0) {
                extra = kv.substring(0, eq);
                value = kv.substring(eq + 1);
            }
        }
        Intent it = new Intent(action);
        if (extra != null) {
            it.putExtra(extra, toInt(value, 0));
        }
        ctx.sendBroadcast(it);
    }

    static int toInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    /** root shell 工具（模块自带 Magisk su，失败时静默退化为应用内调用） */
    static final class Shell {
        static void run(final String cmd) {
            if (!KeyConfig.filled(cmd)) {
                return;
            }
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                        byte[] buf = new byte[512];
                        if (p.getInputStream() != null) {
                            while (p.getInputStream().read(buf) > 0) {
                                // drain
                            }
                        }
                        p.waitFor();
                    } catch (Throwable t) {
                        DpadAvcService.logStatic("shell failed [" + cmd + "]: " + t);
                    }
                }
            }).start();
        }

        static void key(int code) {
            if (code > 0) {
                run("input keyevent " + code);
            }
        }
    }

    /** 播放/暂停：先走 root 注入（各车机播放器都认），不行再用系统派发兜底 */
    static final int KEY_PLAY_PAUSE = 85;

    static void mediaPlayPause() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process p = Runtime.getRuntime().exec(
                            new String[]{"su", "-c", "input keyevent " + KEY_PLAY_PAUSE});
                    byte[] buf = new byte[256];
                    if (p.getInputStream() != null) {
                        while (p.getInputStream().read(buf) > 0) {
                            // drain
                        }
                    }
                    if (p.waitFor() == 0) {
                        DpadAvcService.logStatic("媒体键：root 注入播放/暂停");
                        return;
                    }
                    DpadAvcService.logStatic("媒体键：root 注入失败（退出码非 0），改用系统派发");
                } catch (Throwable t) {
                    DpadAvcService.logStatic("媒体键：root 不可用，改用系统派发 " + t);
                }
                dispatchMediaKey();
            }
        }).start();
    }

    private static void dispatchMediaKey() {
        try {
            Context c = App.ctx();
            android.media.AudioManager am =
                    (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_DOWN, KEY_PLAY_PAUSE, 0));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_UP, KEY_PLAY_PAUSE, 0));
            DpadAvcService.logStatic("媒体键：已通过 AudioManager 派发");
        } catch (Throwable t) {
            DpadAvcService.logStatic("媒体键：派发失败 " + t);
        }
    }
}
