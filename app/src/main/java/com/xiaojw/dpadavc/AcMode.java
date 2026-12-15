package com.xiaojw.dpadavc;

import android.content.Context;
import android.os.SystemClock;

/**
 * 空调模式：由「空调模式切换」指令进入的临时模式。
 *  - 生效期间：方向键全局调温度/风量（每按一次续签超时），中间键 = 空调开关
 *  - 默认 10 秒无方向键操作自动退出（惰性判定：下一次按键时检查过期）
 *  - 再次执行指令可手动退出
 */
final class AcMode {

    /** 无方向键操作自动退出时长 */
    static final long TIMEOUT_MS = 10_000L;

    private static boolean active = false;
    /** 本轮模式的过期时刻（elapsedRealtime 基准） */
    private static long until = 0L;

    private AcMode() {
    }

    /**
     * 进入提示。空调模式是显式开关的状态，进/出都固定 toast + 语音，
     * 不受「执行后语音播报」开关影响（那个开关管的是温度/风量这类调节结果）。
     */
    private static void notifyEnter() {
        DpadAvcService.toast("空调模式：开（10 秒无操作自动退出）");
        CmdRun.speak("进入空调模式");
        DpadAvcService.logStatic("acmode -> enter");
    }

    private static void notifyExit(String why) {
        DpadAvcService.toast("空调模式：已退出" + why);
        CmdRun.speak("已退出空调模式");
        DpadAvcService.logStatic("acmode -> exit " + why);
    }

    /** 指令触发：进入 / 退出切换 */
    static boolean toggle(Context ctx) {
        // 这里只做静默判断：已经超时了就别先喊一句「已退出」再喊「进入」
        if (on(false)) {
            exit();
            notifyExit("");
            return false;
        }
        enter();
        notifyEnter();
        return true;
    }

    static void enter() {
        active = true;
        until = SystemClock.elapsedRealtime() + TIMEOUT_MS;
    }

    static void exit() {
        active = false;
        until = 0L;
    }

    /** 是否处于空调模式；到期则惰性退出（按键路径用这个，超时会提示） */
    static boolean on() {
        return on(true);
    }

    /**
     * @param notifyTimeout 到期时是否 toast + 语音。按键路径传 true —— 否则用户按方向键
     *                      发现没在调温度，会以为功能坏了；指令切换传 false，免得一进一出连喊两句。
     */
    static boolean on(boolean notifyTimeout) {
        if (!active) {
            return false;
        }
        if (SystemClock.elapsedRealtime() > until) {
            exit();
            if (notifyTimeout) {
                notifyExit("（超时）");
            } else {
                DpadAvcService.logStatic("acmode -> timeout (silent)");
            }
            return false;
        }
        return true;
    }

    /** 方向键操作后续签自动退出时间 */
    static void renew() {
        if (active) {
            until = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        }
    }
}
