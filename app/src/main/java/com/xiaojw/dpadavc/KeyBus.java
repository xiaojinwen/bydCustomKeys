package com.xiaojw.dpadavc;

/** 无障碍服务 -> 配置界面 的按键事件通道（同进程静态转发，无 IPC 开销） */
final class KeyBus {

    interface Listener {
        /** @param action KeyEvent.ACTION_DOWN / ACTION_UP */
        void onKey(int code, int action, int repeat);
    }

    /** 学习模式：服务吞掉所有按键，只用于抓键值 */
    static volatile boolean learnMode;
    /** 测试模式：不拦截，仅回显 */
    static volatile boolean testMode;

    static volatile Listener listener;

    private static long lastCode = -1;
    private static long lastTime;

    private static volatile int swallowCode = -1;
    private static long swallowUntil;

    /**
     * 学习完成时调用：这个键后面还有抬起事件，若学习模式已经关掉，
     * 抬起会掉进按键路由，顺手触发这个键原有的映射。这里把残余事件吃掉。
     */
    static void swallowRest(int code) {
        swallowCode = code;
        swallowUntil = System.currentTimeMillis() + 800;
    }

    static boolean shouldSwallow(int code) {
        return code == swallowCode && System.currentTimeMillis() < swallowUntil;
    }

    static void emit(int code, int action, int repeat) {
        lastCode = code;
        lastTime = System.currentTimeMillis();
        Listener l = listener;
        if (l != null) {
            try {
                l.onKey(code, action, repeat);
            } catch (Throwable ignored) {
            }
        }
    }

    static boolean recent(int code) {
        return lastCode == code && System.currentTimeMillis() - lastTime < 1500;
    }
}
