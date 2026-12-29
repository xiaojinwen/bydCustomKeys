package com.xiaojw.dpadavc;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcel;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 小迪 TTS 转发进程（跑在 {@link #PROCESS_NAME} 这个进程名里）。
 *
 * <p><b>为什么需要单独一个进程：</b>
 * FusionUI-13（BydAutoVoiceTTS v15.3.31，包名 com.byd.autovoice.tts）的
 * {@code BydTtsEngineImpl.hasPermission()} 是硬编码包名白名单：
 * <pre>
 *   String pkg = getPackageName(Binder.getCallingPid());   // 遍历 getRunningAppProcesses 取 processName
 *   return "com.byd.launchermap".equals(pkg)
 *        || "com.example.testdemo2".equals(pkg)
 *        || "com.byd.autovoice".equals(pkg);
 * </pre>
 * 不在白名单里，onTransact 直接打「当前应用没有权限===」并返回 false —— 这就是「TTS 一直没反应」的根因。
 * 注意它比对的是**进程名**（RunningAppProcessInfo.processName），不是包名，
 * 所以只要把组件声明到 {@code com.example.testdemo2} 这个进程里，就能过检查，不用改系统 APK、不用额外装包。
 *
 * <p>另外旧代码的事务码是错的：BydTtsEngine 的 AIDL 方法按声明顺序是
 * {@code j=1, k=2, m=3, s=4, w=5, y=6}，
 * {@code s(String, Bundle)}（开始播报）是 <b>4</b>，旧代码用了 3（那是 m(String)，只读一个字符串），
 * 于是把空串当文本发过去，引擎自然不响。
 */
public final class TtsRelay extends Service {

    /** 必须是白名单里的进程名（写在 manifest 的 android:process） */
    public static final String PROCESS_NAME = "com.example.testdemo2";
    /** 主进程发消息用的 what */
    static final int MSG_SPEAK = 1;

    private static final String TAG = "BydTtsRelay";
    private static final String TTS_PKG = "com.byd.autovoice.tts";
    private static final String TTS_ACTION = "com.byd.autovoice.action.tts";
    private static final String DESC_MGR = "com.byd.autovoice.service.tts.TtsEngineManager";
    private static final String DESC_ENGINE = "com.byd.autovoice.service.tts.BydTtsEngine";
    /** TtsEngineManager.u(String) —— 取引擎（onTransact code==1） */
    private static final int TX_GET_ENGINE = 1;

    /**
     * BydTtsEngine 的事务码，按 ROM 反编译真值排（不是猜的）：
     * <pre>
     *   FusionUI-13 / 2511（com.byd.autovoice.service.b.a 的 onTransact）：
     *     1 = k(String, Listener)   注册监听
     *     2 = w(String, Listener)   注销监听
     *     3 = s(String, Bundle)     ★ beginVoice —— 开始播报
     *     4 = y(String)             stopTts —— 停止
     *     5 = m(String)             openConnection
     *     6 = j(String, Bundle)     setParams
     * </pre>
     * 老代码把 4 当成「开始播报」，实际每次都发成了 stopTts —— 这就是小迪一直不响的原因。
     * 这里默认发 3，并靠「回复里有没有附加负载」自动识别：s()/j() 会额外写 int+Bundle，
     * 而 y()/m() 只写 writeNoException（4 字节），所以能分辨出打中的是哪个。
     */
    private static final int[] SPEAK_CODES = {3, 4};
    /** 试出来的可用事务码（默认 3，命中 4 说明是另一版 ROM） */
    private static volatile int speakCode = 3;

    private static volatile IBinder engine;
    private static volatile boolean bound;
    private static volatile boolean connecting;
    /** 引擎还没连上时先存一句，连上后补播（否则开机首句必丢） */
    private static volatile String pending;

    private final Messenger ui = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            if (msg.what == MSG_SPEAK) {
                Bundle b = msg.getData();
                speakNow(b == null ? null : b.getString("text"));
            }
        }
    });

    @Override
    public IBinder onBind(Intent intent) {
        ensureTts();
        log("relay bound by caller");
        return ui.getBinder();
    }

    private static void log(String s) {
        Log.i(TAG, s);
        try {
            Context c = App.ctx();
            if (c == null) {
                return;
            }
            File f = new File(c.getFilesDir(), "ttsrelay.log");
            if (f.length() > 32768) {
                // 简单轮转：超了就从空开始，够用
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            FileWriter w = new FileWriter(f, true);
            w.write(new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + " " + s + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

    /** 连 TTS 引擎（幂等，失败也不抛） */
    private void ensureTts() {
        if (bound || connecting) {
            return;
        }
        connecting = true;
        try {
            Intent it = new Intent(TTS_ACTION);
            it.setPackage(TTS_PKG);
            boolean ok = bindService(it, conn, Context.BIND_AUTO_CREATE);
            log("bind tts -> " + ok);
        } catch (Throwable t) {
            log("bind tts failed: " + t);
        } finally {
            connecting = false;
        }
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            bound = true;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESC_MGR);
                data.writeString(ctxPkg());
                service.transact(TX_GET_ENGINE, data, reply, 0);
                reply.readException();
                IBinder eng = reply.readStrongBinder();
                engine = eng;
                log("engine = " + (eng != null));
                if (eng != null) {
                    String p = pending;
                    if (p != null) {
                        pending = null;
                        log("flush pending: " + p);
                        speakNow(p);
                    }
                }
            } catch (Throwable t) {
                log("take engine failed: " + t);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            engine = null;
            log("tts service disconnected");
        }
    };

    /** 上报给引擎的包名 */
    private String ctxPkg() {
        Context c = App.ctx();
        return c == null ? getPackageName() : c.getPackageName();
    }

    private void speakNow(String text) {
        if (text == null || text.length() == 0) {
            return;
        }
        ensureTts();
        IBinder e = engine;
        if (e == null) {
            pending = text;
            log("engine not ready, queue: " + text);
            return;
        }
        Parcel reply = Parcel.obtain();
        try {
            for (int i = 0; i < SPEAK_CODES.length; i++) {
                int code = i == 0 ? speakCode
                        : (speakCode == SPEAK_CODES[0] ? SPEAK_CODES[1] : SPEAK_CODES[0]);
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESC_ENGINE);
                    data.writeString(""); // s() 的第一个参数服务端没用到
                    Bundle b = new Bundle();
                    b.putString("pkgName", ctxPkg());
                    b.putString("ttsText", text);
                    b.putString("ttsProperty", "");
                    b.putInt("speakerId", 0);
                    data.writeBundle(b);
                    reply.setDataSize(0);
                    reply.setDataPosition(0);
                    boolean ok = e.transact(code, data, reply, 0);
                    int size = reply.dataSize();
                    if (ok && size > 4) {
                        // s()/j() 会额外写 int + Bundle；y()/m() 只有 writeNoException 的 4 字节
                        try {
                            reply.readException();
                        } catch (Throwable ignored) {
                        }
                        if (speakCode != code) {
                            log("事务码自动纠正: " + speakCode + " -> " + code);
                        }
                        speakCode = code;
                        log("speak ok code=" + code + " -> " + text);
                        return;
                    }
                    log("speak code=" + code + " 未命中(ok=" + ok + ", size=" + size + ")");
                } catch (Throwable t) {
                    log("speak code=" + code + " 失败: " + t);
                } finally {
                    data.recycle();
                }
            }
            log("speak 全部候选都失败: " + text);
        } finally {
            reply.recycle();
        }
    }
}
