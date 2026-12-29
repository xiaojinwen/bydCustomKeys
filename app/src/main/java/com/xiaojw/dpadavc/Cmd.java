package com.xiaojw.dpadavc;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 指令引擎：车载快捷指令语法。
 *
 * 分隔符
 *   ▶  多指令连接，从左往右依次执行
 *   @  双指令切换，第一次执行前半段、再执行后半段（等价于【双指令切换】）
 * 指令集
 *   指令集:名称 / 集#名称 / 迪P:名称   引用配置界面里定义的命名指令集
 * 参数
 *   支持 "名:参数"、"名：参数"、"名 参数" 三种写法，也支持【】包裹
 */
public final class Cmd {

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    private Cmd() {
    }

    // ---------------- 入口 ----------------

    /** 异步执行一条指令串（指令里可能带延迟，不能占用按键回调线程） */
    public static void run(final Context ctx, final String text) {
        if (!KeyConfig.filled(text)) {
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    seq(ctx, text, 0);
                } catch (Throwable t) {
                    DpadAvcService.logStatic("cmd failed [" + text + "]: " + t);
                }
            }
        });
    }

    /** 同步执行（指令集内部递归用） */
    static void seq(Context ctx, String text, int depth) {
        if (text == null || depth > 5) {
            return;
        }
        String[] parts = text.replace("→", "▶").replace("\r", "").replace("\n", "▶").split("▶");
        for (String raw : parts) {
            String p = raw.trim();
            if (p.length() == 0) {
                continue;
            }
            int at = p.indexOf('@');
            if (at > 0 && at < p.length() - 1) {
                String a = p.substring(0, at).trim();
                String b = p.substring(at + 1).trim();
                boolean first = toggle(ctx, p);
                seq(ctx, first ? a : b, depth + 1);
                continue;
            }
            execOne(ctx, p, depth);
        }
    }

    /** @ 双指令切换的状态位：true 表示执行前半段 */
    private static boolean toggle(Context ctx, String key) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences("cmdstate", Context.MODE_PRIVATE);
            boolean first = sp.getBoolean("t" + key.hashCode(), true);
            sp.edit().putBoolean("t" + key.hashCode(), !first).commit();
            return first;
        } catch (Throwable t) {
            return true;
        }
    }

    // ---------------- 单条指令 ----------------

    static void execOne(Context ctx, String raw, int depth) {
        String s = norm(raw);
        if (s.length() == 0) {
            return;
        }
        DpadAvcService.logStatic("cmd> " + s);

        // 1) 带分隔符：名:参数
        int c = s.indexOf(':');
        if (c > 0) {
            String head = s.substring(0, c).trim();
            String arg = s.substring(c + 1).trim();
            if (withArg(ctx, head, arg, depth)) {
                return;
            }
        }
        // 2) 空格分隔：名 参数
        int sp = s.indexOf(' ');
        if (sp > 0) {
            String head = s.substring(0, sp).trim();
            String arg = s.substring(sp + 1).trim();
            if (withArg(ctx, head, arg, depth)) {
                return;
            }
        }
        // 3) 无参指令
        if (noArg(ctx, s)) {
            return;
        }
        // 4) 数字尾缀：延迟3 / 风量5 / 温度24
        String tail = trailingNumber(s);
        if (tail != null) {
            String head = s.substring(0, s.length() - tail.length()).trim();
            if (withArg(ctx, head, tail, depth)) {
                return;
            }
        }
        // 5) 自由文本型：提示xxx / 语音xxx
        if (s.length() > 2) {
            if (s.startsWith("提示") && withArg(ctx, "提示", s.substring(2), depth)) {
                return;
            }
            if (s.startsWith("语音") && withArg(ctx, "语音", s.substring(2), depth)) {
                return;
            }
        }
        // 指令库里有、但没执行成功（车机拒绝 / 本车没这个通道）：不能报「未知指令」，
        // 用户会以为自己打错字了。这类失败现在会被如实报出来（返回值不再一律为 true）。
        if (CmdLib.known(s)) {
            DpadAvcService.logStatic("cmd known but not executed: " + s);
            DpadAvcService.toast("车机没执行这条指令：" + s + "（本车可能不支持该车控通道）");
            return;
        }
        DpadAvcService.logStatic("cmd unknown: " + s);
        DpadAvcService.toast("未知指令：" + s);
    }

    /** 归一化：去括号、全角冒号转半角、压缩空白 */
    static String norm(String s) {
        if (s == null) {
            return "";
        }
        String r = s.replace("【", "").replace("】", "")
                .replace("［", "").replace("］", "")
                .replace("：", ":")
                .replace("\u3000", " ")
                .trim();
        while (r.contains("  ")) {
            r = r.replace("  ", " ");
        }
        return r;
    }

    private static String trailingNumber(String s) {
        int i = s.length();
        while (i > 0 && (Character.isDigit(s.charAt(i - 1)) || s.charAt(i - 1) == '.')) {
            i--;
        }
        if (i == s.length() || i == 0) {
            return null;
        }
        return s.substring(i);
    }

    private static int num(String s, int def) {
        try {
            return (int) Double.parseDouble(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    // ---------------- 带参数指令 ----------------

    /** 指令里的停顿（多步视角切换离不开它） */
    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (Throwable ignored) {
        }
    }

    /** 状态类指令执行后按开关播报结果（车机系统 TTS，DiLink 上即小迪语音引擎） */
    private static void say(Context ctx, String text) {
        if (KeyConfig.load(ctx).speakOn) {
            CmdRun.speak(text);
        }
    }

    /**
     * 整车运行模式：成功才播报，失败给 toast。
     * 之前是「先播报后执行」，SDK 没有该 feature 时会喊完却什么都没变，用户分不清是没生效还是没执行。
     */
    private static boolean switchMode(Context ctx, String which, String label) {
        boolean ok = BydCar.operationMode(which);
        if (ok) {
            say(ctx, label);
        } else {
            DpadAvcService.toast("切换" + label + "失败：本车不支持 " + which + " 模式");
        }
        return ok;
    }

    /** 保电模式：true=强制保电，false=智能保电 */
    private static boolean switchSave(Context ctx, boolean force) {
        boolean ok = BydCar.socSave(force);
        if (ok) {
            say(ctx, force ? "强制保电" : "智能保电");
        } else {
            DpadAvcService.toast("切换" + (force ? "强制" : "智能") + "保电失败：本车无保电开关");
        }
        return ok;
    }

    /** 通用开关收尾：成功播报，失败 toast —— 车控不生效时别只喊成功骗人 */
    private static boolean sayOk(Context ctx, boolean ok, String label) {
        if (ok) {
            say(ctx, label);
        } else {
            DpadAvcService.toast(label + "失败：本车没有该车控通道");
        }
        return ok;
    }

    private static boolean withArg(Context ctx, String head, String arg, int depth) {
        String h = norm(head);
        if ("启动应用".equals(h) || "启动".equals(h)) {
            CmdRun.startApp(ctx, arg);
            return true;
        }
        if ("强制关闭".equals(h) || "强关".equals(h)) {
            CmdRun.forceStop(arg);
            return true;
        }
        if ("画中画".equals(h) || "画中画二".equals(h) || "小窗".equals(h)) {
            CmdRun.smallWindow(ctx, arg);
            return true;
        }
        if ("投屏".equals(h)) {
            CmdRun.castTo(ctx, arg);
            return true;
        }
        if ("禁用".equals(h)) {
            CmdRun.setEnabled(arg, false);
            return true;
        }
        if ("启用".equals(h)) {
            CmdRun.setEnabled(arg, true);
            return true;
        }
        if ("提示".equals(h)) {
            DpadAvcService.toast(arg);
            return true;
        }
        if ("语音".equals(h) || "播报".equals(h)) {
            CmdRun.speak(arg);
            return true;
        }
        if ("音量".equals(h) || "导航音量".equals(h)) {
            CmdRun.volume(num(arg, 30));
            return true;
        }
        if ("屏幕亮度".equals(h)) {
            CmdRun.brightness(num(arg, 50));
            return true;
        }
        if ("温度".equals(h)) {
            int v = num(arg, 24);
            setTemp("main", v);
            say(ctx, "温度" + v + "度");
            return true;
        }
        if ("风量".equals(h)) {
            int v = num(arg, 3);
            BydCar.acWind(v);
            say(ctx, "风量" + v + "档");
            return true;
        }
        if ("延迟".equals(h) || "延迟(单位:秒)".equals(h)) {
            return delay(num(arg, 1));
        }
        if ("SHELL".equals(h) || "sh".equalsIgnoreCase(h)) {
            CmdRun.shell(arg);
            return true;
        }
        if (h.endsWith("车窗")) {
            int st = winState(arg);
            if (st > 0) {
                int area = winArea(h);
                if (area > 0) {
                    BydCar.windowCtrl(area, st);
                } else {
                    BydCar.windowAll(st);
                }
                return true;
            }
        }
        if ("点击".equals(h)) {
            String[] xy = arg.toLowerCase().split("x");
            if (xy.length >= 2) {
                CmdRun.tap(num(xy[0], 0), num(xy[1], 0));
                return true;
            }
            return false;
        }
        if ("变量".equals(h)) {
            int eq = arg.indexOf('=');
            if (eq > 0) {
                setVar(ctx, arg.substring(0, eq).trim(), num(arg.substring(eq + 1), 0));
                return true;
            }
            return false;
        }
        if ("指令集".equals(h) || "集".equals(h) || "迪P".equals(h)) {
            String body = CmdBook.body(ctx, arg);
            if (body == null) {
                DpadAvcService.toast("指令集不存在：" + arg);
                return true;
            }
            seq(ctx, body, depth + 1);
            return true;
        }
        if ("高德导航".equals(h) || "高德车机".equals(h)) {
            CmdRun.amapNavi(arg);
            return true;
        }
        if ("摄像头".equals(h)) {
            return cam(num(arg, 0));
        }
        if ("SOC".equals(h) || "保电量".equals(h) || "电量保持".equals(h)) {
            return BydCar.socTarget(num(arg, 25));
        }
        if ("氛围灯色".equals(h) || "氛围灯颜色".equals(h)) {
            return BydCar.ialColor(num(arg, 1));
        }
        if ("氛围灯亮度".equals(h)) {
            return BydCar.ialBrightness(num(arg, 3));
        }
        if ("氛围灯区域".equals(h)) {
            String a = arg.trim();
            int area = (a.startsWith("前")) ? 1 : (a.startsWith("后")) ? 2 : 3;
            return BydCar.ialArea(area);
        }
        if ("天窗开度".equals(h)) {
            return BydCar.moonRoofPercent(num(arg, 50));
        }
        if ("遮阳帘开度".equals(h)) {
            return BydCar.sunshadePercent(num(arg, 50));
        }
        if ("后备箱高度".equals(h)) {
            return BydCar.backDoorHeight(num(arg, 80));
        }
        if ("能量回馈".equals(h) || "回馈".equals(h)) {
            return BydCar.energyFeedback(!("较大".equals(arg) || "大".equals(arg)));
        }
        if ("转向助力".equals(h)) {
            return BydCar.steerAssis(!"运动".equals(arg));
        }
        if ("车控".equals(h)) {
            int eq = arg.indexOf('=');
            if (eq <= 0) {
                return false;
            }
            return carControl(arg.substring(0, eq).trim(), arg.substring(eq + 1).trim());
        }
        if ("仪表亮度".equals(h)) {
            int v = num(arg, 10);
            boolean ok = BydCar.instrumentBright(v);
            if (ok) {
                DpadAvcService.toast("仪表亮度 " + v);
            } else {
                DpadAvcService.toast("仪表亮度调不了：本车没有该通道");
            }
            return ok;
        }
        // 座椅通风 / 加热档位：0 = 关，1~3 档
        if (h.endsWith("通风") || h.endsWith("加热")) {
            int area = h.contains("主驾") ? 1 : h.contains("副驾") ? 2
                    : h.contains("左后") ? 3 : h.contains("右后") ? 4 : 0;
            if (area > 0) {
                boolean heat = h.endsWith("加热");
                int lv = Math.max(0, Math.min(3, num(arg, 0)));
                boolean ok = heat ? BydCar.seatHeat(area, lv) : BydCar.seatVentilate(area, lv);
                DpadAvcService.toast(ok
                        ? (h + (lv == 0 ? " 已关闭" : " 设为 " + lv + " 档"))
                        : (h + "不可用：本车没有该座椅通道"));
                return ok;
            }
        }
        // 车窗目标位置（百分比）：主驾/副驾/左后/右后车窗位置:50
        if (h.endsWith("车窗位置")) {
            int area = h.contains("主驾") ? 1 : h.contains("副驾") ? 2
                    : h.contains("左后") ? 3 : h.contains("右后") ? 4 : 0;
            if (area > 0) {
                int pct = Math.max(0, Math.min(100, num(arg, 50)));
                return BydCar.windowPercent(area, pct);
            }
        }
        // LED 屏（节目/节目组/LED亮度）、车外语音与车外音效、MQTT、车模、壁纸/聊天室这类
        // 都是迪粉桌面自己的生态（依赖它的 di_sp 提权服务和资源包），本模块不做，
        // 也不再假装「已知但不支持」——直接当未知指令，省得用户以为差一步就能用。
        return false;
    }

    /** 车控:名称=值 —— 开关类取「开/关」，其余按数字下发；未知名称返回 false 交给后续解析 */
    private static boolean carControl(String name, String val) {
        boolean on = isOn(val);
        // 运行模式的值是 SDK 常量 1=经济 / 2=运动 / 3=正常，不是常见的 0/1/2。
        // 这里既接受文字（经济/运动/正常），也接受数字直填，避免手写指令踩到跨车型差异。
        if ("运行模式".equals(name)) {
            String v = val == null ? "" : val.trim();
            if ("经济".equals(v) || "ECO".equalsIgnoreCase(v)) {
                return BydCar.operationMode("ECONOMY");
            }
            if ("运动".equals(v) || "SPORT".equalsIgnoreCase(v)) {
                return BydCar.operationMode("SPORT");
            }
            if ("正常".equals(v) || "舒适".equals(v) || "NORMAL".equalsIgnoreCase(v)) {
                return BydCar.operationMode("NORMAL");
            }
            return BydCar.featureByName("运行模式", num(val, 1));
        }
        if (BydCar.hasFeatureAlias(name)) {
            return BydCar.featureByName(name, num(val, on ? 100 : 0));
        }
        if ("开锁方式".equals(name)) {
            return BydCar.lockOff(!("仅驾驶".equals(val) || "驾驶员".equals(val)));
        }
        if ("回家照明".equals(name) || "离家照明".equals(name)) {
            return BydCar.lightDelay("回家照明".equals(name), num(val, 10));
        }
        if ("能量回馈".equals(name)) {
            return BydCar.energyFeedback(!"较大".equals(val));
        }
        if ("转向助力".equals(name)) {
            return BydCar.steerAssis(!"运动".equals(val));
        }
        if ("空调自动模式".equals(name)) {
            return BydCar.acAutoAir("经济".equals(val) || "eco".equalsIgnoreCase(val));
        }
        if (BydCar.hasSwitch(name)) {
            return BydCar.setSwitch(name, on);
        }
        // 任意车控功能常量：车控:SET_XXX=值（名字从「设置 → 车控功能清单」里抄）
        if (name.matches("[A-Z][A-Z0-9_]{2,}")) {
            boolean ok = BydCar.featureStrict(name, num(val, on ? 1 : 0));
            if (!ok) {
                DpadAvcService.toast("车控 " + name + " 未生效，看日志");
            }
            return true; // 语法已认下，成败由 featureStrict 记日志 + 失败提示
        }
        return false;
    }

    private static boolean isOn(String v) {
        if (v == null) {
            return true;
        }
        String s = v.trim();
        return !("关".equals(s) || "off".equalsIgnoreCase(s) || "0".equals(s)
                || "false".equalsIgnoreCase(s) || "关窗".equals(s) || "关闭".equals(s));
    }

    private static boolean delay(int sec) {        try {
            Thread.sleep(Math.max(0, Math.min(600, sec)) * 1000L);
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static void setVar(Context ctx, String name, int v) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences("cmdvars", Context.MODE_PRIVATE);
            sp.edit().putInt("v" + name, v).commit();
            DpadAvcService.logStatic("var " + name + "=" + v);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 无参指令 ----------------

    /** 车窗档位：1 全开 / 2 关闭 / 3 停止 / 4 半开 / 5 透气；返回 0 表示没认出来 */
    private static int winState(String s) {
        if (s.contains("透气")) return 5;
        if (s.contains("半开")) return 4;
        if (s.contains("全开")) return 1;
        if (s.contains("停止") || s.endsWith("停")) return 3;
        if (s.contains("全关") || s.endsWith("关")) return 2;
        if (s.endsWith("开")) return 1;
        return 0;
    }

    /** 车窗位置：1 主驾 / 2 副驾 / 3 左后 / 4 右后；0 表示"全部/未指定" */
    private static int winArea(String s) {
        if (s.contains("主驾") || s.contains("驾驶位")) return 1;
        if (s.contains("副驾") || s.contains("副驾驶")) return 2;
        if (s.contains("左后")) return 3;
        if (s.contains("右后")) return 4;
        return 0;
    }

    private static boolean noArg(Context ctx, String s) {
        // 车窗（离散档位）与锁车：先认这些，避免被后面的「xx开/xx关」误判
        int st = winState(s);
        if (st > 0 && s.contains("车窗")) {
            int area = winArea(s);
            if (area > 0) {
                BydCar.windowCtrl(area, st);
                return true;
            }
            if (s.contains("全部") || s.startsWith("车窗") || s.contains("所有车窗")) {
                BydCar.windowAll(st);
                return true;
            }
        }
        if ("锁车".equals(s) || "上锁".equals(s) || "锁车门".equals(s)) {
            BydCar.doorLock(true);
            return true;
        }
        if ("解锁".equals(s) || "开锁".equals(s) || "解锁车门".equals(s)) {
            BydCar.doorLock(false);
            return true;
        }

        // ---------------- 舒适域（对标迪粉桌面） ----------------
        if ("开无线充".equals(s) || "无线充电开".equals(s)) {
            return sayOk(ctx, BydCar.wirelessCharge(true), "无线充电开");
        }
        if ("关无线充".equals(s) || "无线充电关".equals(s)) {
            return sayOk(ctx, BydCar.wirelessCharge(false), "无线充电关");
        }
        if ("日行灯开".equals(s) || "静默打开日行灯".equals(s)) {
            return sayOk(ctx, BydCar.dayRunningLight(true), "日行灯开");
        }
        if ("日行灯关".equals(s) || "静默关闭日行灯".equals(s)) {
            return sayOk(ctx, BydCar.dayRunningLight(false), "日行灯关");
        }
        if ("引擎模拟开".equals(s)) {
            return sayOk(ctx, BydCar.engineVoice(true), "引擎模拟开");
        }
        if ("引擎模拟关".equals(s)) {
            return sayOk(ctx, BydCar.engineVoice(false), "引擎模拟关");
        }
        if ("氛围灯律动开".equals(s) || "氛围灯律动".equals(s)) {
            return sayOk(ctx, BydCar.lightRhythm(true), "氛围灯律动开");
        }
        if ("氛围灯律动关".equals(s)) {
            return sayOk(ctx, BydCar.lightRhythm(false), "氛围灯律动关");
        }
        if ("开后备箱".equals(s) || "后备箱开".equals(s)) {
            return sayOk(ctx, BydCar.backDoor(true), "后备箱开");
        }
        if ("关后备箱".equals(s) || "后备箱关".equals(s)) {
            return sayOk(ctx, BydCar.backDoor(false), "后备箱关");
        }
        if ("停后备箱".equals(s) || "后备箱暂停".equals(s)) {
            return sayOk(ctx, BydCar.backDoorStop(), "后备箱暂停");
        }
        if ("陡坡缓降开".equals(s) || "开陡坡缓降".equals(s)
                || "打开缓降".equals(s) || "缓降开".equals(s)) {
            return sayOk(ctx, BydCar.hdc(true), "陡坡缓降开");
        }
        if ("陡坡缓降关".equals(s) || "关陡坡缓降".equals(s)
                || "关闭缓降".equals(s) || "缓降关".equals(s)) {
            return sayOk(ctx, BydCar.hdc(false), "陡坡缓降关");
        }
        if ("陡坡缓降".equals(s) || "陡坡缓降切换".equals(s)) {
            int hdcState = BydCar.hdcState();
            return sayOk(ctx, BydCar.hdc(hdcState != 1),
                    hdcState != 1 ? "陡坡缓降开" : "陡坡缓降关");
        }
        if ("里程1清零".equals(s)) {
            return sayOk(ctx, BydCar.clearMileage(1), "里程 1 已清零");
        }
        if ("里程2清零".equals(s)) {
            return sayOk(ctx, BydCar.clearMileage(2), "里程 2 已清零");
        }
        if (s.endsWith("按摩开") || s.endsWith("按摩关")) {
            int area = s.contains("主驾") || s.contains("左前") ? 1
                    : s.contains("副驾") || s.contains("右前") ? 2
                    : s.contains("左后") ? 3 : s.contains("右后") ? 4 : 0;
            if (area > 0) {
                boolean on = s.endsWith("按摩开");
                return sayOk(ctx, BydCar.seatMassage(area, on), s);
            }
        }

        // 360 / 摄像头
        if (is360(s, "360前视角", "前视角", "前视", "360前", "前摄像头")) {
            CmdRun.avc(3001);
            return true;
        }
        if (is360(s, "360后视角", "后视角", "后视", "360后", "后摄像头")) {
            CmdRun.avc(3002);
            return true;
        }
        if (is360(s, "360左视角", "左视角", "左视", "360左", "左摄像头")) {
            CmdRun.avc(3003);
            return true;
        }
        if (is360(s, "360右视角", "右视角", "右视", "360右", "右摄像头")) {
            CmdRun.avc(3004);
            return true;
        }
        if (is360(s, "360前广角", "前广角", "左右鱼眼")) {
            CmdRun.avc(3006);
            return true;
        }
        if (is360(s, "360后广角", "后广角", "四角度鱼眼")) {
            CmdRun.avc(3007);
            return true;
        }
        if ("关摄像头".equals(s) || "退出360".equals(s) || "关360".equals(s)) {
            CmdRun.avcExit();
            return true;
        }
        if ("启动360".equals(s) || "打开360".equals(s) || "360影像".equals(s)
                || "全景影像".equals(s)) {
            // 288 只是「全景影像键」的键值，AVC 收到它不会拉界面（它内部认 294 也不认 288）。
            // 正确做法是显式启动 com.byd.avc/.AutoVideoActivity，失败再退按键。
            if (!CmdRun.avcLaunch(ctx)) {
                CmdRun.avcLaunchByKey();
            }
            return true;
        }
        if ("360前视循环".equals(s) || "前视循环".equals(s)) {
            Actions.run(ctx, "avccycle:front", 0);
            return true;
        }
        if ("360后视循环".equals(s) || "后视循环".equals(s)) {
            Actions.run(ctx, "avccycle:rear", 0);
            return true;
        }
        if ("3D切换".equals(s) || "2D3D切换".equals(s) || "切换3D".equals(s)
                || "360切3D".equals(s) || "切换2D".equals(s)) {
            // AVC 原生的双向开关码 3016：按一次翻一次，不用先判断当前在哪种模式
            Avc3d.toggle();
            return true;
        }
        if ("安全环顾".equals(s)) {
            // 先发 3016 确保真的进了 3D：2D 状态下直接发 3012 会被 AVC 的规则表丢掉，
            // 那样「环顾」就只剩最后几步在动。绕完再 3016 回 2D，最后落到前视 2D。
            CmdRun.avc(3016);
            sleep(700);
            for (int code : new int[]{3012, 3013, 3014, 3015}) {
                sleep(650);
                CmdRun.avc(code);
            }
            sleep(650);
            CmdRun.avc(3016);
            sleep(650);
            CmdRun.avc(3001);
            return true;
        }

        // 车控（私有 feature 通道，真车是否响应取决于车型）
        // 「一键开窗 / 一键关窗」原先是写 SET_CAR_CTRL_WINDOW 百分比，真车无响应，
        // 已从指令库移除；这里保留同名别名并改走车身域离散档位（1 全开 / 2 关闭），
        // 老配置继续能用，新配置请用「车控·车窗」里的 全部车窗:全开/关。
        if ("一键开窗".equals(s) || "开车窗".equals(s)) {
            return BydCar.windowAll(1);
        }
        if ("一键关窗".equals(s) || "关车窗".equals(s)) {
            return BydCar.windowAll(2);
        }
        if ("打开天窗".equals(s)) {
            return sayOk(ctx, BydCar.moonRoof(true), "天窗打开");
        }
        if ("关闭天窗".equals(s) || "仅关天窗".equals(s)) {
            return sayOk(ctx, BydCar.moonRoof(false), "天窗关闭");
        }
        if ("天窗透气".equals(s)) {
            return sayOk(ctx, BydCar.moonRoofVent(), "天窗透气");
        }
        if ("开遮阳帘".equals(s)) {
            return sayOk(ctx, BydCar.sunshade(true), "遮阳帘收起");
        }
        if ("关遮阳帘".equals(s)) {
            return sayOk(ctx, BydCar.sunshade(false), "遮阳帘展开");
        }
        if ("开氛围灯".equals(s) || "氛围灯开".equals(s)) {
            return sayOk(ctx, BydCar.ialBrightness(3), "氛围灯开");
        }
        if ("关氛围灯".equals(s) || "氛围灯关".equals(s)) {
            return sayOk(ctx, BydCar.ialBrightness(0), "氛围灯关");
        }
        if ("运动模式".equals(s) || "SPORT模式".equals(s)) {
            return switchMode(ctx, "SPORT", "运动模式");
        }
        if ("经济模式".equals(s) || "ECO模式".equals(s)) {
            return switchMode(ctx, "ECONOMY", "经济模式");
        }
        if ("正常模式".equals(s) || "舒适模式".equals(s)) {
            return switchMode(ctx, "NORMAL", "舒适模式");
        }
        if ("强制保电".equals(s)) {
            return switchSave(ctx, true);
        }
        if ("智能保电".equals(s)) {
            return switchSave(ctx, false);
        }
        // EV / HEV 驱动模式（混动车型）：SDK 常量 ENERGY_MODE_EV=1 / FORCE_EV=2 / HEV=3
        if ("EV模式".equals(s) || "纯电模式".equals(s) || "EV".equals(s)) {
            int v = BydCar.constInt(BydCar.ENERGY, 1, "ENERGY_MODE_EV");
            return sayOk(ctx, BydCar.energyMode(v), "EV 纯电");
        }
        if ("强制EV".equals(s) || "强制纯电".equals(s)) {
            int v = BydCar.constInt(BydCar.ENERGY, 2, "ENERGY_MODE_FORCE_EV");
            return sayOk(ctx, BydCar.energyMode(v), "强制 EV");
        }
        if ("HEV模式".equals(s) || "混动模式".equals(s) || "HEV".equals(s)) {
            int v = BydCar.constInt(BydCar.ENERGY, 3, "ENERGY_MODE_HEV");
            return sayOk(ctx, BydCar.energyMode(v), "HEV 混动");
        }
        if ("切换保电".equals(s) || "保电切换".equals(s)) {
            // 读得到当前状态（2 强制 / 1 智能）就翻到另一边；读不到按「切强制」处理
            int socState = BydCar.socSaveState();
            return switchSave(ctx, socState != 2);
        }
        if ("最大回馈".equals(s) || "较大回馈".equals(s)) {
            boolean ok = BydCar.energyFeedback(false);
            say(ctx, "最大回馈");
            return ok;
        }
        if ("标准回馈".equals(s)) {
            boolean ok = BydCar.energyFeedback(true);
            say(ctx, "标准回馈");
            return ok;
        }

        // 导航
        if ("返回".equals(s)) {
            DpadAvcService.global("back");
            return true;
        }
        if ("回到主页".equals(s) || "回主页".equals(s) || "主页".equals(s) || "返回桌面".equals(s)) {
            DpadAvcService.global("home");
            return true;
        }
        if ("最近任务".equals(s) || "后台".equals(s)) {
            DpadAvcService.global("recents");
            return true;
        }
        if ("通知栏".equals(s) || "下拉通知栏".equals(s)) {
            DpadAvcService.global("notif");
            return true;
        }
        if ("快捷设置".equals(s) || "下拉快捷设置".equals(s)) {
            DpadAvcService.global("qs");
            return true;
        }
        if ("分屏".equals(s)) {
            DpadAvcService.global("split");
            return true;
        }

        // 系统面板
        if ("无障碍设置".equals(s)) {
            CmdRun.openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            return true;
        }
        if ("ADB设置".equals(s) || "开发者选项".equals(s)) {
            CmdRun.openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            return true;
        }
        if ("开ADB".equals(s) || "打开ADB".equals(s)) {
            CmdRun.adbTcp(true);
            return true;
        }
        if ("关ADB".equals(s) || "关闭ADB".equals(s)) {
            CmdRun.adbTcp(false);
            return true;
        }
        if ("开WIFI".equals(s) || "打开WIFI".equals(s)) {
            CmdRun.wifi(true);
            return true;
        }
        if ("关WIFI".equals(s) || "关闭WIFI".equals(s)) {
            CmdRun.wifi(false);
            return true;
        }
        if ("全屏显示".equals(s)) {
            CmdRun.immersive(true);
            return true;
        }
        if ("退出全屏".equals(s)) {
            CmdRun.immersive(false);
            return true;
        }
        if ("导航栏开关".equals(s)) {
            CmdRun.navBarToggle();
            return true;
        }
        if ("截图".equals(s)) {
            CmdRun.screenshot();
            return true;
        }
        if ("灭屏".equals(s) || "屏息".equals(s) || "息屏".equals(s)) {
            CmdRun.screenOff();
            return true;
        }
        if ("清理加速".equals(s) || "全关应用".equals(s) || "一键清理".equals(s)) {
            CmdRun.killAll();
            return true;
        }
        if ("退出导航".equals(s)) {
            CmdRun.forceStop("com.autonavi.amapauto");
            return true;
        }
        if ("空调面板".equals(s) || "空调悬浮".equals(s)) {
            if (!CmdRun.startFirst(ctx, "com.byd.airconditioning", "com.byd.ac", "com.byd.hvac",
                    "com.byd.vehiclecontrol", "com.byd.accontrol", "com.byd.climate")) {
                DpadAvcService.toast("未找到空调界面");
            }
            return true;
        }
        if ("空白指令".equals(s) || "空白".equals(s)) {
            return true;
        }
        if ("智能助理".equals(s) || "小迪".equals(s)) {
            // KEYCODE_AUTO_MEDIA_VOICE（BYD 平台定义）
            CmdRun.key(290);
            return true;
        }

        // 媒体
        if ("上一曲".equals(s) || "上一个".equals(s)) {
            CmdRun.key(88);
            return true;
        }
        if ("下一曲".equals(s) || "下一个".equals(s)) {
            CmdRun.key(87);
            return true;
        }
        if ("播放".equals(s)) {
            CmdRun.key(126);
            return true;
        }
        if ("暂停".equals(s) || "暂停播放".equals(s)) {
            CmdRun.key(127);
            return true;
        }
        if ("静音".equals(s)) {
            CmdRun.muteToggle();
            return true;
        }
        if ("解除静音".equals(s) || "取消静音".equals(s) || "恢复声音".equals(s)) {
            CmdRun.unmuteMedia();
            return true;
        }
        if ("音量加".equals(s) || "音量+".equals(s)) {
            CmdRun.volumeStep(1);
            return true;
        }
        if ("音量减".equals(s) || "音量-".equals(s)) {
            CmdRun.volumeStep(-1);
            return true;
        }

        // 空调
        if ("空调模式切换".equals(s) || "空调模式".equals(s)) {
            return AcMode.toggle(ctx);
        }
        if ("空调开关".equals(s) || "空调".equals(s)) {
            boolean on = !BydCar.acOn();
            boolean ok = BydCar.ac(on);
            say(ctx, on ? "空调已开启" : "空调已关闭");
            return ok;
        }
        if ("空调开".equals(s)) {
            boolean ok = BydCar.ac(true);
            say(ctx, "空调已开启");
            return ok;
        }
        if ("空调关".equals(s)) {
            boolean ok = BydCar.ac(false);
            say(ctx, "空调已关闭");
            return ok;
        }
        if ("后空调开".equals(s)) {
            return BydCar.acRear(true);
        }
        if ("后空调关".equals(s)) {
            return BydCar.acRear(false);
        }
        if ("内循环".equals(s)) {
            boolean ok = BydCar.acCycle(false);
            say(ctx, "内循环");
            return ok;
        }
        if ("外循环".equals(s)) {
            boolean ok = BydCar.acCycle(true);
            say(ctx, "外循环");
            return ok;
        }
        if ("内外循环".equals(s) || "循环切换".equals(s)) {
            boolean ok = BydCar.acCycleOut();
            say(ctx, BydCar.acCycleNow() ? "外循环" : "内循环");
            return ok;
        }
        if ("自动空调".equals(s)) {
            return BydCar.acCtrlMode(true);
        }
        if ("分控开".equals(s)) {
            return BydCar.acSeparate(true);
        }
        if ("分控关".equals(s)) {
            return BydCar.acSeparate(false);
        }
        if ("通风".equals(s)) {
            return BydCar.acVent(true);
        }
        if ("前除霜".equals(s)) {
            return BydCar.acDefrostToggle(true);
        }
        if ("前除霜开".equals(s)) {
            return BydCar.acDefrost(true, true);
        }
        if ("前除霜关".equals(s)) {
            return BydCar.acDefrost(true, false);
        }
        if ("后除霜".equals(s)) {
            return BydCar.acDefrostToggle(false);
        }
        if ("后除霜开".equals(s)) {
            return BydCar.acDefrost(false, true);
        }
        if ("后除霜关".equals(s)) {
            return BydCar.acDefrost(false, false);
        }
        if ("静默吹脸".equals(s)) {
            return BydCar.acWindMode("face");
        }
        if ("静默吹脚".equals(s)) {
            return BydCar.acWindMode("foot");
        }
        if ("静默吹玻璃".equals(s)) {
            return BydCar.acWindMode("defrost");
        }
        if ("静默吹脸吹脚".equals(s)) {
            return BydCar.acWindMode("facefoot");
        }
        if ("静默吹脸吹玻璃".equals(s)) {
            return BydCar.acWindMode("facedefrost");
        }
        if ("静默吹脚吹玻璃".equals(s)) {
            return BydCar.acWindMode("footdefrost");
        }
        if ("静默吹脸吹脚除霜".equals(s)) {
            return BydCar.acWindMode("facefootdefrost");
        }

        // 已知但依赖私有接口的指令：给出明确说明，而不是「未知指令」
        if (CmdLib.known(s)) {
            notSupported(s);
            return true;
        }
        return false;
    }

    private static boolean is360(String s, String... keys) {
        for (String k : keys) {
            if (k.equals(s)) {
                return true;
            }
        }
        return false;
    }

    private static boolean cam(int id) {
        int[] map = {3001, 3002, 3003, 3004};
        if (id >= 0 && id < map.length) {
            CmdRun.avc(map[id]);
            return true;
        }
        return false;
    }

    private static void setTemp(String area, int v) {
        if (v < 10 || v > 35) {
            DpadAvcService.toast("温度超出范围：" + v);
            return;
        }
        BydCar.acTemp(area, v);
    }

    private static boolean notSupported(String what) {
        DpadAvcService.toast("「" + what + "」需要车机私有接口，当前版本未开放");
        DpadAvcService.logStatic("cmd not supported: " + what);
        return true;
    }
}
