package com.xiaojw.dpadavc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * 空调模式：由「空调模式切换」指令进入的临时模式。
 *  - 生效期间：方向键全局调温度/风量（每按一次续签超时），中间键 = 空调开关
 *  - 默认 10 秒无方向键操作自动退出
 *  - 再次执行指令可手动退出
 *
 * <p>超时由主线程定时器主动触发：到点立刻退出并 toast + 语音。
 * 早期版本是惰性判定（只在收到下一个按键时才检查是否过期），所以用户看到的是
 * 「早就该退出了，非要等我按一下方向键才弹出超时提醒」。
 */
final class AcMode {

    /** 无方向键操作自动退出时长 */
    static final long TIMEOUT_MS = 10_000L;

    private static boolean active = false;
    /** 本轮模式的过期时刻（elapsedRealtime 基准） */
    private static long until = 0L;

    private static final Handler H = new Handler(Looper.getMainLooper());

    /** 到点主动退出：让状态和提示同时发生，不用等下一次按键 */
    private static final Runnable EXPIRE = new Runnable() {
        @Override
        public void run() {
            if (active && SystemClock.elapsedRealtime() >= until) {
                exit();
                notifyExit("（超时）");
            }
        }
    };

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
        schedule();
    }

    static void exit() {
        active = false;
        until = 0L;
        H.removeCallbacks(EXPIRE);
    }

    /** 是否处于空调模式；到期则退出（按键路径用这个） */
    static boolean on() {
        return on(true);
    }

    /**
     * @param notifyTimeout 到期时是否 toast + 语音。正常到点由 {@link #EXPIRE} 主动提示；
     *                      保留这个参数是为了覆盖「定时器被系统掐掉」的极端情况，别让状态卡死。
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

    /** 方向键操作后续签自动退出时间，并重排定时器 */
    static void renew() {
        if (active) {
            schedule();
        }
    }

    /** 重排定时器：按当前时刻重算 until，并撤掉旧的定时任务 */
    private static void schedule() {
        until = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        H.removeCallbacks(EXPIRE);
        H.postDelayed(EXPIRE, TIMEOUT_MS + 200L);
    }
}
