package com.xiaojw.dpadavc;

import android.os.SystemClock;

/**
 * 360 影像的 2D / 3D 模式切换。
 *
 * <p>AVC 里有一个专用的双模式切换码 <b>3016</b>（内部 {@code KEYCODE_UI_2D_SWITCH_3D = 0xBC8}），
 * 车机状态栏上那个「2D/3D」按钮走的就是同一条消息（{@code Message{what=0x3F1, arg1=0xBC8}}
 * → {@code IModeManager}）。它本身是<b>双向开关</b>：AVC 按当前全局标志
 * {@code AVMController.mIs3DModel} 选择规则表
 * （2D 时走 {@code processKeyEventMsg_2D_To_3D}，3D 时走 {@code processKeyEventMsg_3D_To_2D}），
 * 所以不需要我们在本地记状态，推一次就翻一次。
 *
 * <p>注意：{@code 3012/3013/3014/3015} 这些「3D 某方位」码只在 3D 体系下有效，
 * 2D 状态下发过去会被规则表直接丢掉 —— 所以绝对不要用「3001 + 3012 来回发」来模拟切换，
 * 那在冷启动（默认 2D）时按第一下会完全没反应。
 *
 * <p>去抖：AVC 一次按键会派发多帧，700ms 内重复触发只算一次，避免连翻两下又回到原模式。
 */
public final class Avc3d {

    /** 2D ⇄ 3D 切换（KEYCODE_UI_2D_SWITCH_3D） */
    static final int CODE_TOGGLE = 3016;

    /** 两次切换之间的最小间隔 */
    private static final long GAP_MS = 700;

    private static volatile long lastAt = 0;

    /** 记录一下我们最后一次让它切到了哪边，只用于提示文案，不作为下发依据 */
    private static volatile boolean guess3d = false;

    /**
     * 切换一次 2D / 3D。
     *
     * @return true = 真的发出去了；false = 被去抖挡掉
     */
    static boolean toggle() {
        long now = SystemClock.uptimeMillis();
        if (now - lastAt < GAP_MS) {
            return false;
        }
        lastAt = now;
        guess3d = !guess3d;
        DpadAvcService.sendAvc(CODE_TOGGLE);
        return true;
    }

    /** 说明文字（toast 用）：只知道大概切到了哪边 */
    static String modeLabel() {
        return guess3d ? "3D" : "2D";
    }

    /** 界面切走 / 重新进 360 时清掉去抖窗口 */
    static void reset() {
        lastAt = 0;
    }
}
