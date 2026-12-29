package com.xiaojw.dpadavc;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.util.HashMap;

/**
 * 按键手势识别：单击 / 双击 / 长按。
 *  - 只配置了单击 -> 抬起立即执行，零延迟
 *  - 配了双击 -> 抬起后等 doubleMs 再决定单击，期间第二次按下立即执行双击
 *    例外：中间键（和勾了「单击立即触发」的按键）不等双击窗口，按下即执行
 *  - 配了长按 -> 按住 longMs 立即执行长按，抬手不再触发单击
 *  - 未在配置里的键 -> 走 v2.3 的 360 视角原生逻辑（上/下循环，左/右直切）
 */
final class KeyRouter {

    private final DpadAvcService svc;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final HashMap<Integer, State> states = new HashMap<Integer, State>();

    private int lastDir = 0;
    private long lastDispatch = 0;
    private static final long LEGACY_DEBOUNCE_MS = 200;
    /** 360 界面下由本模块默认接管的方向键（上/下循环前视、后视，左/右直切） */
    private static boolean isLegacyKey(int code) {
        return code == 291 || code == 292 || code == 88 || code == 87;
    }

    private static final class State {
        /** 这个键当前是否处于按下状态（不看 repeatCount，有的车机会直接从 repeat>0 开始） */
        boolean down;
        boolean longFired;
        boolean doubleFired;
        boolean singlePending;
        /** 只有单击时才做的事：按下就已经执行过单击，抬手别再补一次 */
        boolean firedOnDown;
        Runnable longTask;
        Runnable singleTask;
    }

    /** 中间键：用户可学习的 midKey；没学习过时 113/164（静音）/293（任务切换）互为别名 */
    private static boolean isMidKey(int code, KeyConfig cfg) {
        return code == cfg.midKey || (Keys.isMidCode(cfg.midKey) && Keys.isMidCode(code));
    }

    KeyRouter(DpadAvcService svc) {
        this.svc = svc;
    }

    void reset() {
        lastDir = 0;
        for (State s : states.values()) {
            if (s.longTask != null) {
                h.removeCallbacks(s.longTask);
            }
            if (s.singleTask != null) {
                h.removeCallbacks(s.singleTask);
            }
        }
        states.clear();
        Actions.resetCycles();
    }

    /** @return true 表示消费掉该按键事件 */
    boolean handle(KeyEvent e) {
        KeyConfig cfg = KeyConfig.load(svc);
        int code = e.getKeyCode();
        KeyConfig.Rule rule = cfg.enabled ? cfg.rule(code) : null;

        // 空调模式（指令进入的临时模式）优先级最高：方向键全局调温度/风量并续签，
        // 中间键 = 空调开关；其余键不拦截、照常走原逻辑。
        // 它是用户显式开启的模式，不受单键停用影响。
        if (AcMode.on()) {
            if (isMidKey(code, cfg)) {
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    DpadAvcService.logStatic("key " + code + " 空调模式 -> 空调开关");
                    Actions.run(svc, "空调开关", code);
                }
                return true;
            }
            if (isLegacyKey(code)) {
                AcMode.renew();
                return acKnob(cfg, code, e);
            }
        }

        if (rule != null && !rule.enabled) {
            // 这条映射被单独停用：不是"吞掉不响应"，而是**完全不接管** —— 内置的中间键/空调/360
            // 也一并不碰，按键原样交给系统。不然用户会觉得"关了还在劫持"。
            cancel(code);
            return false;
        }

        // 内置功能：中间键（出厂是静音）改成播放/暂停；该键配了动作时以配置优先
        // 360 影像在屏时优先切 3D/2D —— 看全景时没人要播放暂停，切模式才是要按的
        if (cfg.avcMid3d && (rule == null || !rule.claimed())
                && isMidKey(code, cfg) && svc.isAvcVisibleNow()) {
            return mid3d(e);
        }

        if (cfg.midPlay && isMidKey(code, cfg) && (rule == null || !rule.claimed())) {
            return midPlay(e);
        }

        // 内置功能：空调界面里方向键调温度/风量；同样以用户配置优先。
        // 360 影像在屏时让位给视角切换（两者同时出现时以 360 为准，别把视角弄坏）
        if (cfg.acKnob && (rule == null || !rule.claimed())
                && isLegacyKey(code) && !svc.isAvcVisibleNow() && svc.isAcVisibleNow()) {
            return acKnob(cfg, code, e);
        }

        if (rule == null) {
            // 这台车有些键长按不上报 repeat，而是另发一个 LP 键值（268→269、290→312 …）。
            // 基础键配了长按就在这里直接执行长按动作，否则 LP 只是被吞掉，用户会觉得长按没反应
            if (cfg.enabled) {
                int base = Keys.baseOfLp(code);
                if (base > 0) {
                    KeyConfig.Rule br = cfg.rule(base);
                    if (br != null && br.enabled && KeyConfig.filled(br.lng)) {
                        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                            markLong(base);
                            DpadAvcService.logStatic("key " + code + " LP -> " + base + " 长按");
                            fire(br, 3, base);
                        }
                        return true;
                    }
                }
            }
            return legacy(code, e);
        }

        if (KeyConfig.COND_AVC.equals(rule.cond) && !svc.isAvcVisibleNow()) {
            DpadAvcService.logStatic("key " + code + " blocked: cond=avc (360 不在屏)");
            return false; // 条件不满足：完全放行原功能
        }
        if (KeyConfig.COND_PKG.equals(rule.cond)) {
            // 指定应用生效：前台包名已知且不在名单里就放行原功能。
            // 名单为空或还没收到过窗口事件（fg 为空）时不设限，避免无障碍刚起来就失灵。
            String fg = svc.fgPackage();
            if (!rule.pkgs.isEmpty() && fg.length() > 0 && !rule.pkgs.contains(fg)) {
                DpadAvcService.logStatic("key " + code + " blocked: cond=pkg fg=" + fg
                        + " 白名单=" + rule.pkgs.size() + " 个应用");
                return false;
            }
        }
        if (!rule.claimed()) {
            // 建了配置项但三条动作都没填：等同于没配置，交回默认 360 逻辑，别把视角切换一起废掉
            return legacy(code, e);
        }
        gesture(cfg, rule, e);
        return true;
    }

    private void gesture(KeyConfig cfg, KeyConfig.Rule rule, KeyEvent e) {
        final int code = e.getKeyCode();
        Integer key = Integer.valueOf(code);
        State st = states.get(key);
        if (st == null) {
            st = new State();
            states.put(key, st);
        }
        int action = e.getAction();

        if (action == KeyEvent.ACTION_DOWN) {
            // 有的车机第一次按下就带 repeat>0（或 reset() 把状态清了），
            // 只看 repeat==0 会漏掉整段长按，所以以「是否已按下」为准
            boolean start = e.getRepeatCount() == 0 || !st.down;
            if (start) {
                st.down = true;
                if (st.singlePending) {
                    // 双击窗口内的第二次按下
                    h.removeCallbacks(st.singleTask);
                    st.singlePending = false;
                    st.doubleFired = true;
                    fire(rule, 2, code);
                } else {
                    st.doubleFired = false;
                }
                st.longFired = false;
                if (st.longTask != null) {
                    h.removeCallbacks(st.longTask);
                    st.longTask = null;
                }
                // 只配了单击（没配双击、没配长按）：按下即执行，不等抬手、不等双击窗口。
                // 360 影像界面的方向键就是这种配置 ——「按下去就切视角」才是想要的，
                // 等 280ms 双击窗口再动手会明显发木；只有真配了双击动作才需要等。
                boolean singleOnly = !KeyConfig.filled(rule.dbl) && !KeyConfig.filled(rule.lng);
                if (singleOnly) {
                    if (KeyConfig.filled(rule.single)) {
                        st.firedOnDown = true;
                        fire(rule, 1, code);
                        return;
                    }
                    // 单击没设但这是 360 方向键：直接走默认切视角，别等抬手
                    if (legacyFallback(code)) {
                        st.firedOnDown = true;
                        return;
                    }
                }
                st.firedOnDown = false;
                if (KeyConfig.filled(rule.lng)) {
                    if (e.getRepeatCount() > 0) {
                        // 已经是重复事件：这个键早就在按着了，直接算长按
                        st.longFired = true;
                        fire(rule, 3, code);
                        return;
                    }
                    final State stRef = st;
                    st.longTask = new Runnable() {
                        @Override
                        public void run() {
                            if (stRef.doubleFired || stRef.singlePending) {
                                return;
                            }
                            stRef.longFired = true;
                            KeyConfig.Rule now = KeyConfig.load(svc).rule(code);
                            if (now != null && now.enabled) {
                                fire(now, 3, code);
                            }
                        }
                    };
                    h.postDelayed(st.longTask, cfg.longMs);
                }
                return;
            }
            // 按住期间的重复事件：正常情况下计时器会自己到点；
            // 若计时器被 reset() 等清掉（longTask==null），这里补一次长按，别让手势白按
            if (!st.longFired && st.longTask == null && KeyConfig.filled(rule.lng)) {
                st.longFired = true;
                DpadAvcService.logStatic("key " + code + " 重复事件 -> 补触发长按 (repeat="
                        + e.getRepeatCount() + ")");
                fire(rule, 3, code);
            }
            return;
        }

        if (action == KeyEvent.ACTION_UP) {
            st.down = false;
            if (st.longTask != null) {
                h.removeCallbacks(st.longTask);
                st.longTask = null;
            }
            if (st.longFired) {
                st.longFired = false;
                return;
            }
            if (st.doubleFired) {
                st.doubleFired = false;
                return;
            }
            if (st.firedOnDown) {
                // 按下时已经执行过单击，抬手什么都不做
                st.firedOnDown = false;
                return;
            }
            if (KeyConfig.filled(rule.dbl) && !noDoubleWait(cfg, rule, code)) {
                // 需要等一个双击窗口
                st.singlePending = true;
                final State stRef = st;
                st.singleTask = new Runnable() {
                    @Override
                    public void run() {
                        if (!stRef.singlePending) {
                            return;
                        }
                        stRef.singlePending = false;
                        KeyConfig.Rule now = KeyConfig.load(svc).rule(code);
                        if (now != null && now.enabled) {
                            fire(now, 1, code);
                        }
                    }
                };
                h.postDelayed(st.singleTask, cfg.doubleMs);
            } else {
                fire(rule, 1, code);
            }
        }
    }

    /**
     * 是否跳过双击等待，按下即执行单击。
     * 完全由配置决定：中间键是「默认打开」（新建/老配置缺省时按中间键给 true），
     * 但用户可以在编辑页关掉，重新等双击间隔。
     */
    private boolean noDoubleWait(KeyConfig cfg, KeyConfig.Rule rule, int code) {
        return rule.fast;
    }

    /** 映射被停用时清掉这个键还没执行的手势任务，避免停用后还冒出一次单击/长按 */
    private void cancel(int code) {
        Integer key = Integer.valueOf(code);
        State st = states.get(key);
        if (st == null) {
            return;
        }
        if (st.longTask != null) {
            h.removeCallbacks(st.longTask);
        }
        if (st.singleTask != null) {
            h.removeCallbacks(st.singleTask);
        }
        states.remove(key);
    }

    /**
     * 长按已经由别的路径触发（LP 键值 / repeat 兜底）时，标记出来并清掉待发任务，
     * 免得抬手再补一个单击。
     */
    private void markLong(int code) {        Integer key = Integer.valueOf(code);
        State st = states.get(key);
        if (st == null) {
            st = new State();
            states.put(key, st);
        }
        if (st.longTask != null) {
            h.removeCallbacks(st.longTask);
            st.longTask = null;
        }
        if (st.singleTask != null) {
            h.removeCallbacks(st.singleTask);
            st.singleTask = null;
        }
        st.singlePending = false;
        st.firedOnDown = false;
        st.longFired = true;
    }

    private void fire(KeyConfig.Rule rule, int gesture, int code) {
        String action = gesture == 1 ? rule.single : (gesture == 2 ? rule.dbl : rule.lng);
        String g = gesture == 1 ? "单击" : (gesture == 2 ? "双击" : "长按");
        String effective = action;
        if (!KeyConfig.filled(effective)) {
            // 该手势没设置：360 界面下方向键仍按模块默认行为切视角，其余键重放原键值
            if (legacyFallback(code)) {
                DpadAvcService.logStatic("key " + code + " " + g + " -> 360默认切换");
                return;
            }
            effective = "orig";
        }
        DpadAvcService.logStatic("key " + code + " " + g + " -> " + effective);
        Actions.run(svc, effective, code);
    }

    // ---------------- v2.3 原生 360 逻辑 ----------------

    /** 中间键 -> 播放/暂停：按下时注入一次，抬起也吞掉，避免顺带触发静音 */
    private boolean midPlay(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Actions.mediaPlayPause();
            DpadAvcService.logStatic("key " + code + " 中间键 -> 播放/暂停");
        }
        return true;
    }

    /** 360 界面里的中间键 -> 2D / 3D 切换（按下即执行，抬起吞掉） */
    private boolean mid3d(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            if (Avc3d.toggle()) {
                DpadAvcService.logStatic("key " + code + " 360 中间键 -> 2D/3D 切换"
                        + "（推测现在 " + Avc3d.modeLabel() + "）");
                DpadAvcService.toast("360：切换 2D / 3D");
            }
        }
        return true;
    }

    // ---------------- 空调界面方向键调节 ----------------

    private int lastAcKey = 0;
    private long lastAcAt = 0;

    /**
     * 空调界面生效：上=温度+1℃，下=温度-1℃，右=风量+1档，左=风量-1档。
     * 方向键事件整个吞掉（含抬起），避免顺带触发原功能的切歌/切视角。
     * 键值按标准媒体键走：87 = MEDIA_NEXT（右）、88 = MEDIA_PREVIOUS（左）。
     */
    private boolean acKnob(KeyConfig cfg, int code, KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) {
            return true;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastAcAt < 180 && lastAcKey == code) {
            return true;
        }
        lastAcKey = code;
        lastAcAt = now;
        int v = BydCar.AC_READ_FAIL;
        String what = "";
        switch (code) {
            case 291:
                v = BydCar.acTempStep(1);
                what = "温度+1℃";
                break;
            case 292:
                v = BydCar.acTempStep(-1);
                what = "温度-1℃";
                break;
            case 87:
                v = BydCar.acWindStep(1);
                what = "风量+1档";
                break;
            case 88:
                v = BydCar.acWindStep(-1);
                what = "风量-1档";
                break;
            default:
                return true;
        }
        if (cfg.speakOn && v != BydCar.AC_READ_FAIL) {
            CmdRun.speak(code == 291 || code == 292
                    ? "温度" + v + "度" : "风量" + v + "档");
        }
        DpadAvcService.logStatic("key " + code + " 空调调节 -> " + what
                + (v == BydCar.AC_READ_FAIL ? "（未生效）" : " -> " + v));
        return true;
    }

    private boolean legacy(int code, KeyEvent e) {
        if (!isLegacyKey(code)) {
            return false;
        }
        if (!KeyConfig.load(svc).avcDefault) {
            return false; // 内置的 360 切换被关掉了：完全放行原功能
        }
        if (!svc.isAvcVisibleNow()) {
            return false;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) {
            return true;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastDispatch < LEGACY_DEBOUNCE_MS) {
            return true;
        }
        int pick = pickLegacy(code);
        if (pick == 0) {
            return true;
        }
        lastDispatch = now;
        DpadAvcService.sendAvc(pick);
        DpadAvcService.logStatic("key " + code + " 默认 360 切换 -> " + pick);
        return true;
    }

    /** 手势路径下的兜底：某个手势没配动作时，360 界面里仍执行默认的视角切换 */
    private boolean legacyFallback(int code) {
        if (!isLegacyKey(code) || !KeyConfig.load(svc).avcDefault || !svc.isAvcVisibleNow()) {
            return false;
        }
        int pick = pickLegacy(code);
        if (pick == 0) {
            return false;
        }
        DpadAvcService.sendAvc(pick);
        return true;
    }

    private int pickLegacy(int code) {
        switch (code) {
            case 87:
                lastDir = 0;
                return 3004;
            case 88:
                lastDir = 0;
                return 3003;
            case 291:
                if (lastDir != 1) {
                    Actions.resetCycle(true);
                }
                lastDir = 1;
                return Actions.nextCycle(true);
            case 292:
                if (lastDir != 2) {
                    Actions.resetCycle(false);
                }
                lastDir = 2;
                return Actions.nextCycle(false);
            default:
                return 0;
        }
    }
}
