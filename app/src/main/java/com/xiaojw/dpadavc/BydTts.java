package com.xiaojw.dpadavc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;

/**
 * 小迪 TTS 直连通道。
 *
 * 为什么不能直接用 TextToSpeech：
 *  - 车机上声明标准 TTS_SERVICE 的是 com.byd.autovoice.MyTextToSpeechService，
 *    但它的 speak() 里有包名白名单（只放 com.huawei.maps.car.app / com.huawei.hibaic.adshmiic），
 *    其它包一律返回 -1 且不合成 —— 这就是"调小迪 TTS 没反应"的根因；
 *  - 真正的讯飞语音引擎在 com.byd.autovoice.tts，只暴露私有 AIDL（com.byd.autovoice.action.tts），
 *    没有声明 android.intent.action.TTS_SERVICE，框架根本看不见它。
 *
 * 这里走私有 AIDL：bindService → TtsEngineManager.u(ttsSource) 拿到 BydTtsEngine →
 * s(text, Bundle{ttsText,...})。方法名被混淆，事务码按 onTransact 的 packed-switch 定死：
 *   TtsEngineManager: 1 = u(String), 2 = p()
 *   BydTtsEngine:     1 = k(String,Listener) 2 = w(String,Listener) 3 = s(String,Bundle)
 *                     4 = y(String) 5 = m(String) 6 = j(String,Bundle)
 * 失败一律静默降级到系统 TTS，不影响按键流程。
 */
final class BydTts {

    private static final String PKG = "com.byd.autovoice.tts";
    private static final String ACTION = "com.byd.autovoice.action.tts";
    private static final String DESC_MGR = "com.byd.autovoice.service.tts.TtsEngineManager";
    private static final String DESC_ENGINE = "com.byd.autovoice.service.tts.BydTtsEngine";
    /** 事务码：BydTtsEngine.s(String, Bundle) = 开始播报 */
    private static final int TX_START_TTS = 3;
    /** 事务码：TtsEngineManager.u(String) = 取引擎 */
    private static final int TX_GET_ENGINE = 1;
    private static final String SOURCE = "dpadavc";

    private static volatile IBinder engine;
    private static volatile boolean bound;
    private static volatile long lastFailAt;
    private static String connState = "idle";

    private BydTts() {
    }

    /** 是否已拿到引擎（可用才走私有通道） */
    static boolean ready() {
        return engine != null && engine.isBinderAlive();
    }

    static String state() {
        return connState + (engine != null ? " (engine ok)" : "");
    }

    /** 只在服务起来时调一次；连不上就算了，后面走系统 TTS */
    static synchronized void ensureBound(Context ctx) {
        if (bound || ctx == null) {
            return;
        }
        bound = true;
        try {
            Intent it = new Intent(ACTION);
            it.setPackage(PKG);
            boolean ok = ctx.bindService(it, conn, Context.BIND_AUTO_CREATE);
            connState = ok ? "binding" : "bind refused";
            DpadAvcService.logStatic("BydTts bind -> " + connState);
        } catch (Throwable t) {
            connState = "bind failed: " + t;
            DpadAvcService.logStatic("BydTts bind failed: " + t);
        }
    }

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESC_MGR);
                data.writeString(SOURCE);
                service.transact(TX_GET_ENGINE, data, reply, 0);
                reply.readException();
                IBinder eng = reply.readStrongBinder();
                engine = eng;
                connState = eng == null ? "engine null" : "connected";
                DpadAvcService.logStatic("BydTts connected, engine=" + (eng != null));
            } catch (Throwable t) {
                connState = "handshake failed: " + t;
                DpadAvcService.logStatic("BydTts handshake failed: " + t);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            engine = null;
            connState = "disconnected";
            DpadAvcService.logStatic("BydTts disconnected");
        }
    };

    /**
     * 让小迪念一句话。
     *
     * @return true 表示已经交给语音引擎（没有异常）；false 表示这条路不通，调用方该降级
     */
    static boolean speak(Context ctx, String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        ensureBound(ctx);
        IBinder e = engine;
        if (e == null) {
            return false;
        }
        // 连续失败时歇一会儿，别每次按键都去撞一次异常
        if (System.currentTimeMillis() - lastFailAt < 5000) {
            return false;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_ENGINE);
            data.writeString(""); // s() 的第一个参数服务端没用到
            Bundle b = new Bundle();
            b.putString("pkgName", ctx.getPackageName());
            b.putString("ttsText", text);
            b.putString("ttsProperty", "");
            b.putInt("speakerId", 0);
            data.writeBundle(b);
            e.transact(TX_START_TTS, data, reply, 0);
            reply.readException();
            DpadAvcService.logStatic("BydTts speak -> " + text);
            return true;
        } catch (Throwable t) {
            lastFailAt = System.currentTimeMillis();
            DpadAvcService.logStatic("BydTts speak failed: " + t);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
