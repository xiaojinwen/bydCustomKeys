package com.xiaojw.dpadavc;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 车机探针（App 内版）：把开发/排查要依赖的事实一次性采集出来。
 *
 * <p>对应命令行版 tools/car_probe.sh，但不用 adb、不用电脑：
 * 在「设置 → 工具 → 车机探针」点一下即可，结果可复制/存到 Download。
 *
 * <p>采集内容：
 * <ol>
 *   <li>系统版本（型号 / Android / build id）；</li>
 *   <li>自己与语音三包的版本；（3）语音引擎 dex 里白名单进程名是否还在（现场扫 APK，不靠记忆）；</li>
 *   <li>无障碍开关与心跳；</li>
 *   <li>模块目录、脚本是否 CRLF、service 日志尾部（走 su）；</li>
 *   <li>TTS 转发日志；</li>
 *   <li>su / Magisk 状态；（8）引擎侧 logcat 关键行；（9）车控常量数量。</li>
 * </ol>
 *
 * <p>注意：会读 5MB 的 dex 并执行 su，必须放在后台线程调用。
 */
final class CarProbe {

    private CarProbe() {
    }

    static String collect(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sec(sb, "1. 系统");
        kv(sb, "model", android.os.Build.MODEL);
        kv(sb, "android", android.os.Build.VERSION.RELEASE + " sdk=" + android.os.Build.VERSION.SDK_INT);
        kv(sb, "build_id", android.os.Build.DISPLAY);
        kv(sb, "incremental", android.os.Build.VERSION.INCREMENTAL);

        sec(sb, "2. 安装状态");
        kv(sb, "self_ver", ver(ctx, ctx.getPackageName()));
        kv(sb, "tts_ver", ver(ctx, "com.byd.autovoice.tts"));
        kv(sb, "autovoice_ver", ver(ctx, "com.byd.autovoice"));
        // 按键处理耗时：优化效果的客观指标（每 50 次汇总，见运行日志 "key perf"）
        kv(sb, "key_perf", DpadAvcService.keyPerfSummary());

        sec(sb, "3. 语音引擎 dex 白名单（现场扫）");
        scanDex(ctx, sb);

        sec(sb, "4. 无障碍与心跳");
        try {
            kv(sb, "enabled_a11y", Settings.Secure.getString(ctx.getContentResolver(),
                    "enabled_accessibility_services"));
            kv(sb, "a11y_master", Settings.Secure.getString(ctx.getContentResolver(),
                    "accessibility_enabled"));
        } catch (Throwable t) {
            sb.append("读设置失败: ").append(t).append('\n');
        }
        try {
            File hb = new File(ctx.getFilesDir(), "hb");
            if (hb.exists()) {
                String s = readText(hb);
                kv(sb, "hb", s);
                String ts = s.split(" ")[0];
                long age = System.currentTimeMillis() - Long.parseLong(ts);
                kv(sb, "hb_age_s", String.valueOf(age / 1000));
            } else {
                kv(sb, "hb", "(无心跳文件)");
            }
        } catch (Throwable t) {
            kv(sb, "hb", "读取失败 " + t);
        }

        sec(sb, "5. 模块目录（su）");
        sb.append(sh("ls /data/adb/modules 2>/dev/null | tr '\\n' ' '")).append('\n');
        sb.append("module.prop: ")
                .append(sh("grep -m1 '^version=' /data/adb/modules/bydcustomkeys/module.prop 2>/dev/null"))
                .append('\n');
        sb.append("CRLF 检查: ")
                .append(sh("for f in service.sh customize.sh post-fs-data.sh uninstall.sh; do "
                        + "p=/data/adb/modules/bydcustomkeys/$f; [ -f $p ] || continue; "
                        + "a=$(wc -c < $p|tr -d ' '); b=$(tr -d '\\r' < $p|wc -c|tr -d ' '); "
                        + "[ \"$a\" = \"$b\" ] && echo \"$f=LF\" || echo \"$f=CRLF\"; done | tr '\\n' ' '"))
                .append('\n');
        sb.append("--- service log tail ---\n");
        sb.append(sh("tail -12 /data/adb/modules/bydcustomkeys/bydCustomKeys.log 2>/dev/null")).append('\n');

        sec(sb, "6. TTS 转发日志（ttsrelay.log）");
        File relay = new File(ctx.getFilesDir(), "ttsrelay.log");
        if (relay.exists()) {
            sb.append(tail(readText(relay), 25)).append('\n');
        } else {
            sb.append("(无 ttsrelay.log —— 还没触发过播报，或 relay 进程没起来)\n");
        }

        sec(sb, "7. su / Magisk");
        kv(sb, "su_id", sh("id").split("\n")[0]);
        kv(sb, "magisk", sh("magisk -v 2>/dev/null"));

        sec(sb, "8. 引擎侧日志（最近 4000 行）");
        sb.append(sh("logcat -d -t 4000 2>/dev/null | grep -a -E "
                + "'BydTtsEngineImpl|当前应用没有权限|BydTtsRelay|startTts' | tail -25")).append('\n');
        kv(sb, "denied_count", sh("logcat -d -t 4000 2>/dev/null | grep -a -c '当前应用没有权限'"));

        sec(sb, "9. 车控");
        kv(sb, "byd_usable", String.valueOf(BydCar.usable()));
        kv(sb, "features", String.valueOf(BydCar.features().size()));
        kv(sb, "tts_state", BydTts.state());

        kv(sb, "generated", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        return sb.toString();
    }

    // ---------------- 采集辅助 ----------------

    private static void sec(StringBuilder sb, String title) {
        sb.append('\n').append("===== ").append(title).append(" =====\n");
    }

    private static void kv(StringBuilder sb, String k, String v) {
        sb.append(k).append(" = ").append(v == null ? "null" : v).append('\n');
    }

    private static String ver(Context ctx, String pkg) {
        try {
            return ctx.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Throwable t) {
            return "(未安装)";
        }
    }

    /** 现场扫 BydAutoVoiceTTS 的 classes.dex，确认白名单进程名还在不在 */
    private static void scanDex(Context ctx, StringBuilder sb) {
        String apk = null;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo("com.byd.autovoice.tts", 0);
            apk = ai.sourceDir;
        } catch (Throwable t) {
            sb.append("tts apk 未安装: ").append(t).append('\n');
            return;
        }
        ZipFile zf = null;
        InputStream in = null;
        try {
            zf = new ZipFile(apk);
            ZipEntry e = zf.getEntry("classes.dex");
            if (e == null) {
                sb.append("(classes.dex 不存在)\n");
                return;
            }
            in = zf.getInputStream(e);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            byte[] dex = bos.toByteArray();
            kv(sb, "dex_bytes", String.valueOf(dex.length));
            for (String s : new String[]{"com.byd.launchermap", "com.example.testdemo2",
                    "com.byd.autovoice", "BydTtsEngine", "ttsText", "TtsEngineManager"}) {
                kv(sb, s, contains(dex, s) ? "有" : "无");
            }
        } catch (Throwable t) {
            sb.append("读 apk 失败: ").append(t).append('\n');
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            try {
                if (zf != null) zf.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean contains(byte[] hay, String needle) {
        byte[] n = needle.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i + n.length <= hay.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (hay[i + j] != n[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static String readText(File f) {
        InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        } catch (Throwable t) {
            return "";
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String tail(String s, int lines) {
        if (s == null || s.length() == 0) {
            return "";
        }
        String[] arr = s.split("\n");
        int from = Math.max(0, arr.length - lines);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < arr.length; i++) {
            sb.append(arr[i]).append('\n');
        }
        return sb.toString().trim();
    }

    /** 跑一条 shell（su -c），拿 stdout，失败返回带说明的字符串 */
    private static String sh(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder out = new StringBuilder();
            String line;
            long deadline = System.currentTimeMillis() + 10000;
            while ((line = r.readLine()) != null) {
                out.append(line).append('\n');
                if (System.currentTimeMillis() > deadline) {
                    break;
                }
            }
            r.close();
            try {
                p.waitFor();
            } catch (Throwable ignored) {
            }
            return out.toString().trim();
        } catch (Throwable t) {
            return "(su 失败: " + t + ")";
        }
    }
}
