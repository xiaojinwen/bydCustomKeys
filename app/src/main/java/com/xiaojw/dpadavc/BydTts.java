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
 *   <li><b>事务码（ROM 反编译真值，别猜）</b>：FusionUI-13 / 2511 的
 *       {@code com.byd.autovoice.service.b.a.onTransact} 里
 *       {@code 1=k(注册监听) 2=w(注销) 3=s(String,Bundle) 4=y(stopTts) 5=m(openConnection) 6=j(setParams)}。
 *       开始播报是 {@code s} = <b>3</b>；旧代码发 4（= stopTts），所以每次都在「停止播报」，
 *       小迪自然一直不响。现在默认 3，并用「回复是否带 int+Bundle」自动纠正跨版本差异。</li>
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
    /**
     * BydTtsEngine 开始播报的事务码。
     *
     * <p>ROM 反编译真值（FusionUI-13 / 2511，{@code com.byd.autovoice.service.b.a.onTransact}）：
     * {@code 1=k(注册监听) 2=w(注销) 3=s(String,Bundle) 4=y(stopTts) 5=m(openConnection) 6=j(setParams)}。
     * 也就是说 <b>3 才是 beginVoice</b>，旧代码写的 4 其实是「停止播报」—— 这就是小迪一直不响的根因。
     * 这里给 {3,4} 两个候选，靠「回复里有没有 int+Bundle 负载」自动判断命中哪个（y/m 只写 noException）。
     */
    private static final int[] SPEAK_CODES = {3, 4};
    private static volatile int speakCode = 3;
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

    // ---------------- 底包（Di3.0 2511）的广播通道 ----------------
    // 底包里没有 com.byd.autovoice.tts 这个包（那是 FusionUI 融合包才带的独立 TTS 模块），
    // 小迪的播报入口在 com.byd.autovoice 自己的广播接收器上：
    //   action : com.byd.autovoice.MAP_TTS
    //   组件   : com.byd.autovoice/com.byd.autovoice.broadreceiver.TTSReceiver
    //   extras : broad_message（要念的文字）/ package_name（必须是 "com.byd.automap"，
    //            接收器只校验这个字符串，不校验真实发送者）/ broad_message_id（int）
    // 接收器带 android:permission="com.byd.autovoice.permission.tts"，保护级别 signature|privileged。
    // 我们拿不到这个签名权限，但**以 root 发广播能过**：ActivityManagerService.checkComponentPermission
    // 对 uid 0 直接返回 GRANTED。所以这里：自己持有权限就本进程发，否则走 su am broadcast。
    private static final String BC_ACTION = "com.byd.autovoice.MAP_TTS";
    private static final String BC_RECEIVER = "com.byd.autovoice/com.byd.autovoice.broadreceiver.TTSReceiver";
    private static final String BC_PERM = "com.byd.autovoice.permission.tts";
    private static final String BC_FAKE_PKG = "com.byd.automap";
    private static volatile String bcState = "未尝试";
    /** 权限结果缓存：运行期不会变，查一次就够（每帧查 PMS 是白花 binder） */
    private static volatile Boolean bcPermCache;
    /** 去抖：400ms 内的重复文本只发一次，避免指令串联时连念两遍 */
    private static volatile String lastText;
    private static volatile long lastTextAt;

    static String broadcastState() {
        return bcState;
    }

    private static boolean hasBcPerm(Context ctx) {
        Boolean c = bcPermCache;
        if (c != null) {
            return c.booleanValue();
        }
        boolean ok = false;
        try {
            ok = ctx != null && ctx.checkSelfPermission(BC_PERM)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
        }
        bcPermCache = Boolean.valueOf(ok);
        return ok;
    }

    /** 走底包的 MAP_TTS 广播让小迪念一句；成功与否都写日志 */
    static boolean speakBroadcast(Context ctx, String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (text.equals(lastText) && now - lastTextAt < 400) {
            return true;   // 去抖：刚念过同一句
        }
        lastText = text;
        lastTextAt = now;
        boolean hasPerm = hasBcPerm(ctx);
        if (hasPerm) {
            try {
                Intent it = new Intent(BC_ACTION);
                it.setComponent(new ComponentName("com.byd.autovoice",
                        "com.byd.autovoice.broadreceiver.TTSReceiver"));
                it.putExtra("broad_message", text);
                it.putExtra("package_name", BC_FAKE_PKG);
                it.putExtra("broad_message_id", 1);
                ctx.sendBroadcast(it);
                bcState = "本进程广播已发（持有 " + BC_PERM + "）";
                lastRoute = "broadcast";
                DpadAvcService.logStatic("BydTts 广播播报 -> " + text);
                return true;
            } catch (Throwable t) {
                DpadAvcService.logStatic("BydTts 本进程广播失败: " + t);
            }
        }
        // 没权限：用 root 发（uid 0 过 checkComponentPermission）。
        // 走常驻 root 壳，不 fork su；注意这条路拿不到 rc（要 rc 用 speakBroadcastVerified）
        String cmd = broadcastCommand(text);
        long t0 = android.os.SystemClock.uptimeMillis();
        boolean ok = RootShell.run(cmd);
        long cost = android.os.SystemClock.uptimeMillis() - t0;
        bcState = ok ? ("已交给 root 壳（入队 " + cost + "ms）") : "root 不可用";
        if (ok) {
            lastRoute = "broadcast";
            DpadAvcService.logStatic("BydTts 广播入队 " + cost + "ms -> " + text);
        } else {
            DpadAvcService.logStatic("BydTts 广播失败：root 不可用");
        }
        return ok;
    }

    /** 带 rc 校验的广播（手动验证用，会等 am 跑完；自动播报不走这条） */
    static boolean speakBroadcastVerified(Context ctx, String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        if (hasBcPerm(ctx)) {
            return speakBroadcast(ctx, text);
        }
        String cmd = broadcastCommand(text);
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            byte[] buf = new byte[512];
            StringBuilder sb = new StringBuilder();
            java.io.InputStream in = p.getInputStream();
            int n;
            while ((n = in.read(buf)) > 0) {
                sb.append(new String(buf, 0, n));
            }
            int rc = p.waitFor();
            long cost = android.os.SystemClock.uptimeMillis() - t0;
            String out = sb.toString().replace('\n', ' ').trim();
            bcState = "rc=" + rc + "（" + cost + "ms）" + (out.length() == 0 ? "" : " " + out);
            DpadAvcService.logStatic("BydTts 广播验证 rc=" + rc + " 耗时 " + cost + "ms " + out);
            if (rc == 0) {
                lastRoute = "broadcast";
            }
            return rc == 0;
        } catch (Throwable t) {
            bcState = "root 广播失败: " + t;
            return false;
        }
    }

    private static String broadcastCommand(String text) {
        return "am broadcast -n " + BC_RECEIVER
                + " -a " + BC_ACTION
                + " --es broad_message " + shellQuote(text)
                + " --es package_name " + BC_FAKE_PKG
                + " --ei broad_message_id 1";
    }

    /** 单引号包裹 + 转义，避免文本里的空格/引号把命令拆散 */
    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** relay 或直连任意一条通就算可用（界面显示用） */
    static boolean ready() {
        return relay != null || (engine != null && engine.isBinderAlive());
    }

    static String state() {
        StringBuilder sb = new StringBuilder("relay=").append(relayState).append(" / code=").append(speakCode);
        if (engine != null) {
            sb.append(" / direct=engine ok");
        }
        sb.append(" / 广播=").append(bcState);
        return sb.toString();
    }

    /** 服务起来时预热：先把 relay 进程拉起来，它自己去连 TTS */
    static synchronized void ensureBound(Context ctx) {
        if (relayTried || ctx == null) {
            return;
        }
        relayTried = true;
        // 底包（Di3.0 2511）没有 com.byd.autovoice.tts 这个包：连 relay 都不必起，
        // 省掉一个常驻子进程（约 15~25MB）和一次白连
        if (!pkgInstalled(ctx, PKG)) {
            relayState = "本 ROM 无 " + PKG + "，跳过";
            DpadAvcService.logStatic("BydTts：未安装 " + PKG + "，relay 不启动（走广播/标准 TTS）");
            return;
        }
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

    private static boolean pkgInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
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
        if (speakAidlOnly(ctx, text)) {
            return true;
        }
        // 底包（Di3.0 2511）没有 com.byd.autovoice.tts，走 MAP_TTS 广播
        return speakBroadcast(ctx, text);
    }

    /** 上一次成功的通道：relay / direct / broadcast / none */
    private static volatile String lastRoute = "none";

    static String lastRoute() {
        return lastRoute;
    }

    /** 只走 AIDL（relay 优先、本进程直连兜底），底包上通常会失败 */
    static boolean speakAidlOnly(Context ctx, String text) {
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
                lastRoute = "relay";
                return true;
            } catch (Throwable t) {
                relay = null;
                relayState = "send failed";
                DpadAvcService.logStatic("BydTts relay send failed: " + t);
            }
        }
        if (speakDirect(ctx, text)) {
            lastRoute = "direct";
            return true;
        }
        lastRoute = "none";
        return false;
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
        Parcel reply = Parcel.obtain();
        try {
            for (int i = 0; i < SPEAK_CODES.length; i++) {
                int code = i == 0 ? speakCode
                        : (speakCode == SPEAK_CODES[0] ? SPEAK_CODES[1] : SPEAK_CODES[0]);
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESC_ENGINE);
                    data.writeString("");
                    Bundle b = new Bundle();
                    b.putString("pkgName", ctx.getPackageName());
                    b.putString("ttsText", text);
                    b.putString("ttsProperty", "");
                    b.putInt("speakerId", 0);
                    data.writeBundle(b);
                    reply.setDataSize(0);
                    reply.setDataPosition(0);
                    boolean ok = e.transact(code, data, reply, 0);
                    int size = reply.dataSize();
                    if (ok && size > 4) {
                        try {
                            reply.readException();
                        } catch (Throwable ignored) {
                        }
                        speakCode = code;
                        DpadAvcService.logStatic("BydTts direct speak ok code=" + code + " -> " + text);
                        return true;
                    }
                    DpadAvcService.logStatic("BydTts direct code=" + code
                            + " 未命中(ok=" + ok + ", size=" + size + ")");
                } catch (Throwable t) {
                    DpadAvcService.logStatic("BydTts direct code=" + code + " 失败: " + t);
                } finally {
                    data.recycle();
                }
            }
            lastFailAt = System.currentTimeMillis();
            return false;
        } finally {
            reply.recycle();
        }
    }
}
