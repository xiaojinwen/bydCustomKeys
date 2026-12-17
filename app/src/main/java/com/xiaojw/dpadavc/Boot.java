package com.xiaojw.dpadavc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机自启第二保险。
 *
 * <p>主力是模块的 service.sh（root 直接写 secure 设置并轮询到真正绑定）。
 * 万一模块脚本没跑起来（比如刷入方式不标准、Magisk 未执行 late_start service），
 * 这里在收到开机广播时从 app 侧再补一次 root 启用，保证「开机就有无障碍」。
 *
 * <p>只在检测到尚未启用时才动手：重写一次设置会让系统断连再重绑，
 * 已经连上时再写反而会闪一下。
 */
public final class Boot extends BroadcastReceiver {

    static final String QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent == null || intent.getAction() == null ? "" : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !QUICKBOOT.equals(action)) {
            return;
        }
        if (A11y.selfEnabled(ctx)) {
            DpadAvcService.logStatic("boot: 无障碍已启用，跳过自启补授权");
            return;
        }
        String err = A11y.enableByRoot();
        DpadAvcService.logStatic("boot: enableByRoot -> " + (err == null ? "ok" : err));
    }
}
