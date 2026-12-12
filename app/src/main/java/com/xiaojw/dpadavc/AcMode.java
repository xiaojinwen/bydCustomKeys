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

    /** 指令触发：进入 / 退出切换，带 toast 与语音提示 */
    static boolean toggle(Context ctx) {
        if (on()) {
            exit();
            DpadAvcService.toast("空调模式：已退出");
            if (KeyConfig.load(ctx).speakOn) {
                CmdRun.speak("已退出空调模式");
            }
            DpadAvcService.logStatic("acmode -> exit");
            return false;
        }
        enter();
        DpadAvcService.toast("空调模式：开（10 秒无操作自动退出）");
        if (KeyConfig.load(ctx).speakOn) {
            CmdRun.speak("进入空调模式");
        }
        DpadAvcService.logStatic("acmode -> enter");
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

    /** 是否处于空调模式；到期则惰性退出 */
    static boolean on() {
        if (!active) {
            return false;
        }
        if (SystemClock.elapsedRealtime() > until) {
            exit();
            DpadAvcService.logStatic("acmode -> timeout");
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
