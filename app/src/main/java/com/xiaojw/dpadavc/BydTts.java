package com.xiaojw.dpadavc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcel;

/**
 * 小迪 TTS 通道（主进程侧）。
 *
 * <p>FusionUI-13 实测结论（反编译 BydAutoVoiceTTS v15.3.31 / com.byd.autovoice.tts）：
 * <ol>
 *   <li><b>包名白名单</b>：{@code BydTtsEngineImpl.hasPermission()} 硬编码只放
 *       {@code com.byd.launchermap} / {@code com.example.testdemo2} / {@code com.byd.autovoice}，
 *       且比对的是 <b>进程名</b>（遍历 getRunningAppProcesses 取 processName）。
 *       普通包名调进来直接「当前应用没有权限===」返回 false。</li>
 *   <li><b>事务码</b>：BydTtsEngine 的 AIDL 按声明顺序是
 *       {@code j=1, k=2, m=3, s=4, w=5, y=6}，开始播报的 {@code s(String, Bundle)} 是 <b>4</b>。
 *       旧代码用 3（那是 {@code m(String)}，只读一个字符串），把空串当文本发过去，引擎当然不响。</li>
 * </ol>
 *
 * <p>所以这里改走 {@link TtsRelay}：它在 {@code com.example.testdemo2} 这个进程名里连引擎，
 * 天然通过白名单；主进程通过 Messenger 把要念的文字丢过去。
 * relay 不可用时再退回本进程直连（事务码已修正），两条路都记日志。
 */
final class BydTts {

    private static final String PKG = "com.byd.autovoice.tts";
    private static final String ACTION = "com.byd.autovoice.action.tts";
    private static final String DESC_MGR_REAL = "com.byd.autovoice.service.tts.TtsEngineManager";
    private static final String DESC_ENGINE = "com.byd.autovoice.service.tts.BydTtsEngine";
    /** TtsEngineManager.u(String) 取引擎 */
    private static final int TX_GET_ENGINE = 1;
    /** BydTtsEngine.s(String, Bundle) 开始播报 —— 注意是 4，不是 3 */
    private static final int TX_START_TTS = 4;
    private static final String SOURCE = "dpadavc";

    /** relay 的 Messenger（跨进程） */
    private static volatile Messenger relay;
    private static volatile boolean relayTried;
    private static String relayState = "idle";

    /** 兜底直连用 */
    private static volatile IBinder engine;
    private static volatile boolean directBound;
    private static volatile long lastFailAt;

    private BydTts() {
    }

    /** relay 或直连任意一条通就算可用（界面显示用） */
    static boolean ready() {
        return relay != null || (engine != null && engine.isBinderAlive());
    }

    static String state() {
        StringBuilder sb = new StringBuilder("relay=").append(relayState);
        if (engine != null) {
            sb.append(" / direct=engine ok");
        }
        return sb.toString();
    }

    /** 服务起来时预热：先把 relay 进程拉起来，它自己去连 TTS */
    static synchronized void ensureBound(Context ctx) {
        if (relayTried || ctx == null) {
            return;
        }
        relayTried = true;
        try {
            Intent it = new Intent(ctx, TtsRelay.class);
            boolean ok = ctx.bindService(it, relayConn, Context.BIND_AUTO_CREATE);
            relayState = ok ? "binding" : "bind refused";
            DpadAvcService.logStatic("BydTts relay bind -> " + relayState);
        } catch (Throwable t) {
            relayState = "bind failed";
            DpadAvcService.logStatic("BydTts relay bind failed: " + t);
        }
    }

    private static final ServiceConnection relayConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            relay = new Messenger(service);
            relayState = "connected";
            DpadAvcService.logStatic("BydTts relay connected");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            relay = null;
            // 允许下次播报自动重连（relay 进程被系统回收后不该永久沉默）
            relayTried = false;
            relayState = "disconnected";
            DpadAvcService.logStatic("BydTts relay disconnected");
        }
    };

    /**
     * 让小迪念一句话。
     *
     * @return true 表示已经交给语音通道；false 表示两条路都不通，调用方该降级
     */
    static boolean speak(Context ctx, String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        ensureBound(ctx);
        Messenger m = relay;
        if (m != null) {
            try {
                Message msg = Message.obtain(null, TtsRelay.MSG_SPEAK);
                Bundle box = new Bundle();
                box.putString("text", text);
                msg.setData(box);
                m.send(msg);
                DpadAvcService.logStatic("BydTts relay speak -> " + text);
                return true;
            } catch (Throwable t) {
                relay = null;
                relayState = "send failed";
                DpadAvcService.logStatic("BydTts relay send failed: " + t);
            }
        }
        return speakDirect(ctx, text);
    }

    // ---------------- 兜底：本进程直连（白名单可能拦，但不影响其它路径） ----------------

    private static synchronized void bindDirect(Context ctx) {
        if (directBound) {
            return;
        }
        directBound = true;
        try {
            Intent it = new Intent(ACTION);
            it.setPackage(PKG);
            ctx.bindService(it, directConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            DpadAvcService.logStatic("BydTts direct bind failed: " + t);
        }
    }

    private static final ServiceConnection directConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESC_MGR_REAL);
                data.writeString(SOURCE);
                service.transact(TX_GET_ENGINE, data, reply, 0);
                reply.readException();
                engine = reply.readStrongBinder();
                DpadAvcService.logStatic("BydTts direct engine=" + (engine != null));
            } catch (Throwable t) {
                DpadAvcService.logStatic("BydTts direct handshake failed: " + t);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            engine = null;
        }
    };

    private static boolean speakDirect(Context ctx, String text) {
        bindDirect(ctx);
        IBinder e = engine;
        if (e == null) {
            return false;
        }
        if (System.currentTimeMillis() - lastFailAt < 5000) {
            return false;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_ENGINE);
            data.writeString("");
            Bundle b = new Bundle();
            b.putString("pkgName", ctx.getPackageName());
            b.putString("ttsText", text);
            b.putString("ttsProperty", "");
            b.putInt("speakerId", 0);
            data.writeBundle(b);
            e.transact(TX_START_TTS, data, reply, 0);
            reply.readException();
            DpadAvcService.logStatic("BydTts direct speak -> " + text);
            return true;
        } catch (Throwable t) {
            lastFailAt = System.currentTimeMillis();
            DpadAvcService.logStatic("BydTts direct speak failed: " + t);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
