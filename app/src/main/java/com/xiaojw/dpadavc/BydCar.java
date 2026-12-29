package com.xiaojw.dpadavc;

import android.content.Context;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 比亚迪车控反射桥。
 *
 * 官方开放平台 SDK 的实现在 boot classpath（android.hardware.bydauto.*），接口按
 * 《比亚迪智慧开放平台 Api 说明书 V1.0.5》第 6 章反射调用，编译期不产生依赖，
 * 非 BYD 车机上调用只会返回 false，不会崩。
 *
 * 权限：BYDAUTO_AC_COMMON / _GET / _SET 等属运行时权限，模块开机时由 service.sh 用
 * pm grant 授予。set 接口建议在 ON 挡电下操作。
 */
public final class BydCar {

    /** 各子模块的设备类（文档命名规律：android.hardware.bydauto.<模块>.BYDAuto<模块>Device） */
    static final String AC = "android.hardware.bydauto.ac.BYDAutoAcDevice";
    static final String BODY = "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice";
    static final String LIGHT = "android.hardware.bydauto.light.BYDAutoLightDevice";
    static final String DOOR = "android.hardware.bydauto.doorlock.BYDAutoDoorLockDevice";
    static final String SETTING = "android.hardware.bydauto.setting.BYDAutoSettingDevice";
    static final String MEDIA = "android.hardware.bydauto.mediacenter.BYDAutoMediaCenterDevice";
    static final String GEARBOX = "android.hardware.bydauto.gearbox.BYDAutoGearboxDevice";
    static final String ENERGY = "android.hardware.bydauto.energy.BYDAutoEnergyDevice";
    static final String PANO = "android.hardware.bydauto.panorama.BYDAutoPanoramaDevice";
    static final String ADAS = "android.hardware.bydauto.adas.BYDAutoADASDevice";
    static final String POWER = "android.hardware.bydauto.power.BYDAutoPowerDevice";
    static final String STAT = "android.hardware.bydauto.statistic.BYDAutoStatisticDevice";
    static final String CHARGER = "android.hardware.bydauto.charger.BYDAutoChargerDevice";
    /** 充电/保电域（SOC 保电开关在这里，注意不是上面的 charger 域） */
    static final String CHARGING = "android.hardware.bydauto.charging.BYDAutoChargingDevice";
    /** 仪表域（里程清零、仪表背光） */
    static final String INSTRUMENT = "android.hardware.bydauto.instrument.BYDAutoInstrumentDevice";
    /** 发动机域（低速行人提示音 / 引擎模拟） */
    static final String ENGINE = "android.hardware.bydauto.engine.BYDAutoEngineDevice";
    static final String SPECIAL = "android.hardware.bydauto.special.BYDAutoSpecialDevice";

    private static final Map<String, Object> INST = new HashMap<String, Object>();
    private static Context ctx;

    static void init(Context c) {
        ctx = c == null ? null : c.getApplicationContext();
        logAcConsts();
    }

    /** 把车控关键常量的解析结果打进日志：车控不生效时一眼能看出是常量没找到 */
    static void logAcConsts() {
        DpadAvcService.logStatic("ac consts: MAIN=" + constInt(AC, -1, "AC_TEMPERATURE_MAIN")
                + " DEPUTY=" + constInt(AC, -1, "AC_TEMPERATURE_DEPUTY")
                + " OC=" + constInt(AC, -1, "AC_TEMPERATURE_UNIT_OC")
                + " OF=" + constInt(AC, -1, "AC_TEMPERATURE_UNIT_OF")
                + " SRC_UI=" + constInt(AC, -1, "AC_CTRL_SOURCE_UI_KEY")
                + " SRC_VOICE=" + constInt(AC, -1, "AC_CTRL_SOURCE_VOICE")
                + " SUCCESS=" + constInt(AC, -1, "AC_COMMAND_SUCCESS"));
    }

    static boolean usable() {
        return ctx != null && exists(AC);
    }

    static boolean exists(String cls) {
        try {
            Class.forName(cls);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 取设备单例，失败返回 null（结果缓存，避免每次按键都 ClassNotFound） */
    static synchronized Object device(String cls) {
        if (ctx == null) {
            return null;
        }
        if (INST.containsKey(cls)) {
            return INST.get(cls);
        }
        Object dev = null;
        try {
            Class<?> c = Class.forName(cls);
            try {
                Method m = c.getMethod("getInstance", Context.class);
                dev = m.invoke(null, ctx);
            } catch (Throwable ignored) {
                Method m = c.getMethod("getInstance");
                dev = m.invoke(null);
            }
        } catch (Throwable t) {
            DpadAvcService.logStatic("byd " + cls + " unavailable: " + t);
        }
        INST.put(cls, dev);
        return dev;
    }

    // ---------------- 反射工具 ----------------

    /** 读 public static final int 常量，支持多个候选名 */
    static int constInt(String cls, int def, String... names) {
        try {
            Class<?> c = Class.forName(cls);
            for (String n : names) {
                try {
                    Field f = c.getField(n);
                    f.setAccessible(true);
                    return f.getInt(null);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    /**
     * 按名字找 BYDAutoFeatureIds 里的 feature id。
     *
     * <p>SDK 把常量同时声明在顶级类和 {@code $Energy} / {@code $Charging} 这类内部类里，
     * 老版本只查顶级类；个别车型的顶级类缺字段时就会「常量没找到 → 指令静默失败」。
     * 这里顶级类找不到就按模块依次翻内部类，都找不到才返回 def。
     */
    static int featId(String name, int def) {
        Integer cached;
        synchronized (FEAT_ID_CACHE) {
            cached = FEAT_ID_CACHE.get(name);
        }
        if (cached != null) {
            int v = cached.intValue();
            return v == Integer.MIN_VALUE ? def : v;
        }
        int v = lookupFeatId(name);
        synchronized (FEAT_ID_CACHE) {
            FEAT_ID_CACHE.put(name, Integer.valueOf(v));
        }
        return v == Integer.MIN_VALUE ? def : v;
    }

    /** feature 常量名 -> id（含「没找到」的哨兵），避免每次写车控都反射一遍 */
    private static final HashMap<String, Integer> FEAT_ID_CACHE = new HashMap<String, Integer>();
    private static volatile Class<?>[] INNER_CACHE;

    private static int lookupFeatId(String name) {
        int miss = Integer.MIN_VALUE;
        int v = constInt(FEATURE_IDS, miss, name);
        if (v != miss) {
            return v;
        }
        // 内部类不再写死名单：BYDAutoFeatureIds 有 30+ 个 $Xxx 模块类，
        // 写死七个的话别的域（Adas/Instrument/Engine…）的常量永远找不到。
        for (Class<?> inner : innerFeatureClasses()) {
            v = constInt(inner.getName(), miss, name);
            if (v != miss) {
                return v;
            }
        }
        return miss;
    }

    private static Class<?>[] innerFeatureClasses() {
        Class<?>[] c = INNER_CACHE;
        if (c != null) {
            return c;
        }
        try {
            c = Class.forName(FEATURE_IDS).getDeclaredClasses();
        } catch (Throwable t) {
            c = new Class<?>[0];
        }
        INNER_CACHE = c;
        return c;
    }

    /** 按名字 + 参数个数找方法（兼容重载与形参类型差异） */
    private static Method find(Class<?> c, String name, int argc) {
        String key = c.getName() + "#" + name + "/" + argc;
        synchronized (METHOD_CACHE) {
            if (METHOD_CACHE.containsKey(key)) {
                return METHOD_CACHE.get(key);
            }
        }
        Method hit = null;
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == argc) {
                hit = m;
                break;
            }
        }
        // 连「找不到」也缓存：键位的车里没有这个方法时，以前每次按键都要扫一遍 getMethods()
        synchronized (METHOD_CACHE) {
            METHOD_CACHE.put(key, hit);
        }
        return hit;
    }

    /** 方法查找缓存（含 null 命中），键 = 类名#方法名/参数个数 */
    private static final HashMap<String, Method> METHOD_CACHE = new HashMap<String, Method>();

    /**
     * 按候选方法名调用。argv 里只放 int / boolean，其余类型按 0 填充。
     *
     * @return 调用成功（不判断业务返回值）为 true
     */
    static boolean call(String cls, Object[] argv, String... names) {
        return invoke(cls, argv, names) != null;
    }

    /**
     * BYD 设备方法的返回值约定：{@code >= 0} 成功，负数（0x8000_000x）是错误码
     * （-2147482645 非法值、-2147482648 不支持/无权限/未下发）。
     */
    private static boolean rcOk(Integer rc) {
        return rc != null && rc.intValue() >= 0;
    }

    /**
     * 调用设备自己的 {@code int xxx(int)} 方法并返回错误码。
     *
     * <p>比通用 feature 写口可靠：SDK 的设备方法里带参数校验和「对外常量 -> 总线取值」
     * 的重映射（例如 {@code setOperationMode} 会把 ECONOMY 1 发成 2），照着常量名硬写
     * feature 会得到相反的模式。
     *
     * @return 方法返回值；方法不存在 / 签名不符 / 抛异常返回 null
     */
    private static Integer invokeIntMethod(Object dev, String name, int value) {
        if (dev == null) {
            return null;
        }
        Method m = find(dev.getClass(), name, 1);
        if (m == null) {
            return null;
        }
        Class<?>[] pt = m.getParameterTypes();
        if (pt[0] != int.class && pt[0] != Integer.class) {
            return null;
        }
        try {
            Object r = m.invoke(dev, Integer.valueOf(value));
            DpadAvcService.logStatic("byd " + m.getDeclaringClass().getSimpleName()
                    + "." + name + "(" + value + ") -> " + r);
            return Integer.valueOf(toInt(r));
        } catch (Throwable t) {
            DpadAvcService.logStatic("byd " + name + "(" + value + ") failed: " + cause(t));
            return null;
        }
    }

    /** 调用无参 int getter：读不到返回 null（用于「写完回读」，判断是不是真的生效） */
    private static Integer callGetInt(String devCls, String method) {
        Object dev = device(devCls);
        if (dev == null) {
            return null;
        }
        Method m = find(dev.getClass(), method, 0);
        if (m == null) {
            return null;
        }
        try {
            return Integer.valueOf(toInt(m.invoke(dev)));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 空调类 set 接口返回 AC_COMMAND_*（成功=0，其余是 INVALID_VALUE / TIMEOUT / BUSY / FAILED）。
     * 以前只要不抛异常就算成功，车机明确拒绝也会被记成"已执行"，所以单独判一下返回值。
     */
    private static boolean callAc(String cls, Object[] argv, String... names) {
        Integer rc = invoke(cls, argv, names);
        if (rc == null) {
            return false;
        }
        return rc.intValue() == constInt(AC, 0, "AC_COMMAND_SUCCESS");
    }

    /** 车身/设置类 set 接口：返回 0 表示成功（其余是 BYD 的错误码） */
    private static boolean callOk(String cls, Object[] argv, String... names) {
        Integer rc = invoke(cls, argv, names);
        return rc != null && rc.intValue() == 0;
    }

    /** @return 方法返回值（int 化）；找不到方法或抛异常返回 null */
    private static Integer invoke(String cls, Object[] argv, String... names) {
        Object dev = device(cls);
        if (dev == null) {
            return null;
        }
        for (String name : names) {
            Method m = find(dev.getClass(), name, argv.length);
            if (m == null) {
                continue;
            }
            try {
                Class<?>[] pt = m.getParameterTypes();
                Object[] args = new Object[pt.length];
                for (int i = 0; i < pt.length; i++) {
                    Object v = i < argv.length ? argv[i] : Integer.valueOf(0);
                    if (pt[i] == int.class || pt[i] == Integer.class) {
                        args[i] = Integer.valueOf(v instanceof Boolean
                                ? (((Boolean) v).booleanValue() ? 1 : 0)
                                : toInt(v));
                    } else if (pt[i] == boolean.class || pt[i] == Boolean.class) {
                        args[i] = Boolean.valueOf(v instanceof Boolean
                                ? ((Boolean) v).booleanValue() : toInt(v) != 0);
                    } else if (pt[i] == long.class) {
                        args[i] = Long.valueOf(toInt(v));
                    } else {
                        args[i] = v;
                    }
                }
                Object r = m.invoke(dev, args);
                DpadAvcService.logStatic("byd " + simple(cls) + "." + name + " -> " + r);
                return Integer.valueOf(toInt(r));
            } catch (Throwable t) {
                DpadAvcService.logStatic("byd " + simple(cls) + "." + name + " failed: " + cause(t));
            }
        }
        return null;
    }

    private static int toInt(Object v) {
        if (v instanceof Integer) {
            return ((Integer) v).intValue();
        }
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        return 0;
    }

    private static String cause(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null) {
            c = c.getCause();
        }
        return c.getClass().getSimpleName() + (c.getMessage() == null ? "" : (": " + c.getMessage()));
    }

    private static String simple(String cls) {
        int i = cls.lastIndexOf('.');
        return i < 0 ? cls : cls.substring(i + 1);
    }

    private static boolean hinted;

    /** 车控接口缺失只提示一次，避免每次按键都弹窗 */
    static void hintOnce() {
        if (hinted) {
            return;
        }
        hinted = true;
        DpadAvcService.toast("这台车机未提供 BYD 车控接口，车控指令不可用");
    }

    // ---------------- 空调 ----------------

    private static int src() {
        // AC_CTRL_SOURCE_UI_KEY 触屏/按键；取不到就退 1
        return constInt(AC, 1, "AC_CTRL_SOURCE_UI_KEY");
    }

    /** 统一收口：识别到的车控指令一律算已处理，失败只提示一次 */
    private static boolean done(boolean ok) {
        if (!ok) {
            hintOnce();
        }
        return true;
    }

    static boolean ac(boolean on) {
        return done(callAc(AC, new Object[]{Integer.valueOf(src())}, on ? "start" : "stop"));
    }

    static boolean acRear(boolean on) {
        return done(callAc(AC, new Object[]{Integer.valueOf(src())},
                on ? "startRearAc" : "stopRearAc"));
    }

    /** 空调当前是否开启；判断不了按「关」处理 */
    static boolean acOn() {
        Object dev = device(AC);
        if (dev == null) {
            return false;
        }
        try {
            Method m = find(dev.getClass(), "getAcStartState", 0);
            return m != null && toInt(m.invoke(dev)) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 单窗控制（BYDAutoBodyworkDevice.setBodyWindowCtrlState）。
     * area：1 主驾 / 2 副驾 / 3 左后 / 4 右后（左前=驾驶侧）
     * state：1 全开 / 2 关闭 / 3 停止 / 4 半开 / 5 透气（对应 SDK 的 WINDOW_* 常量）
     */
    static boolean windowCtrl(int area, int state) {
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(area), Integer.valueOf(state)},
                "setBodyWindowCtrlState");
        DpadAvcService.logStatic("车窗 area=" + area + " state=" + state + " -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 四窗一起设同一个状态（setAllWindowState） */
    static boolean windowAll(int state) {
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(state), Integer.valueOf(state),
                Integer.valueOf(state), Integer.valueOf(state)}, "setAllWindowState");
        DpadAvcService.logStatic("车窗 全部 state=" + state + " -> " + (ok ? "OK" : "失败"));
        return ok ? ok : windowCtrl(1, state) && windowCtrl(2, state)
                && windowCtrl(3, state) && windowCtrl(4, state);
    }

    /** 锁车 / 解锁（BYDAutoSettingDevice.setDoorLock：1 锁 / 0 解锁） */
    static boolean doorLock(boolean lock) {
        int want = lock ? 1 : 0;
        Integer before = callGetInt(SETTING, "getDoorLock");
        if (before != null && before.intValue() == want) {
            DpadAvcService.logStatic("门锁：当前已经是「" + (lock ? "上锁" : "解锁") + "」，跳过");
            return true;
        }
        boolean ok = callOk(SETTING, new Object[]{Integer.valueOf(want)}, "setDoorLock");
        // 回读 getDoorLock()（feature 2213，和写入同一个编码）：
        // 车控域要求车辆静止 + 智能钥匙在车内，条件不满足时 rc 仍是 0 但门不动。
        Integer cur = callGetInt(SETTING, "getDoorLock");
        DpadAvcService.logStatic("门锁 " + (lock ? "上锁" : "解锁") + " -> " + (ok ? "OK" : "失败")
                + (cur == null ? "" : "（回读 " + cur + "）")
                + (cur != null && cur.intValue() != want
                ? " 车机没执行：确认在 ON 挡、钥匙在车内" : ""));
        return ok;
    }

    /** 风量 1~7 */
    static boolean acWind(int level) {
        int v = Math.max(1, Math.min(7, level));
        boolean ok = callAc(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(v)},
                "setAcWindLevel");
        if (ok) {
            lastWind = v;
        }
        return ok;
    }

    /** 温度：area=main/deputy/rear，摄氏 17~33 */
    static boolean acTemp(String area, int celsius) {
        String name = "AC_TEMPERATURE_" + ("deputy".equals(area) ? "DEPUTY"
                : ("rear".equals(area) ? "REAR" : "MAIN"));
        int id = constInt(AC, 0, name);
        // 单位：开放平台文档叫 AC_TEMPERATURE_UNIT_OC（摄氏）/ _OF（华氏）。
        // 传错单位会被当成华氏，24℉ 直接越界，车机安静地拒绝 —— 这就是"上下键不调温度"的元凶之一
        int unit = constInt(AC, 0,
                "AC_TEMPERATURE_UNIT_OC", "AC_TEMPERATURE_UNIT_CELSIUS", "AC_TEMPERATURE_UNIT_C");
        // 第三个参数是「控制途径」（触屏/语音），不是分控方式
        int ctrl = src();
        boolean ok = callAc(AC, new Object[]{Integer.valueOf(id), Integer.valueOf(celsius),
                Integer.valueOf(ctrl), Integer.valueOf(unit)}, "setAcTemperature");
        if (!ok) {
            DpadAvcService.logStatic("acTemp 失败: area=" + area + " value=" + celsius
                    + " type=" + id + " src=" + ctrl + " unit=" + unit);
        }
        if (ok && !"deputy".equals(area) && !"rear".equals(area)) {
            lastTemp = celsius;
        }
        return ok;
    }

    // ---- 空调界面方向键调节用的当前值：优先读车机 getter，读不到用上次设置值 ----

    private static int lastTemp = 24;
    private static int lastWind = 3;
    /** getter 读不出有效值时的哨兵 */
    static final int AC_READ_FAIL = Integer.MIN_VALUE;

    /** 尝试从车机读主驾温度（摄氏）；固件 getter 拼写和签名不一，逐个试，读不出返回 AC_READ_FAIL */
    private static int acTempRead() {
        Object dev = device(AC);
        if (dev == null) {
            return AC_READ_FAIL;
        }
        int area = constInt(AC, 0, "AC_TEMPERATURE_MAIN");
        // 单位必须用 SDK 真实的常量名：AC_TEMPERATURE_UNIT_OC=1 是摄氏、OF=0 是华氏。
        // 老代码写的 AC_TEMPERATURE_UNIT_CELSIUS / _C 在本 ROM 里不存在，
        // constInt 退回默认值 0 —— 那正好是「华氏」！于是读回来是 70 多（华氏），
        // 再按摄氏夹到 33℃，上下键调温度就会跳。
        int unit = constInt(AC, 1, "AC_TEMPERATURE_UNIT_OC",
                "AC_TEMPERATURE_UNIT_CELSIUS", "AC_TEMPERATURE_UNIT_C");
        String[] names = {"getTemprature", "getTemperature", "getAcTemperature"};
        Object[][] args = {
                new Object[]{Integer.valueOf(area), Integer.valueOf(unit)},
                new Object[]{Integer.valueOf(area)},
                new Object[]{}
        };
        for (String n : names) {
            for (Object[] a : args) {
                Method m = find(dev.getClass(), n, a.length);
                if (m == null) {
                    continue;
                }
                try {
                    Object r = m.invoke(dev, a);
                    if (r instanceof Number) {
                        int v = ((Number) r).intValue();
                        // 返回值可能是摄氏原值或 ×10 编码，靠有效区间区分
                        int c;
                        if (v >= 17 && v <= 33) {
                            c = v;
                        } else if (v >= 170 && v <= 330) {
                            c = v / 10;
                        } else {
                            continue;
                        }
                        if (c >= 17 && c <= 33) {
                            return c;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return AC_READ_FAIL;
    }

    /** 尝试从车机读风量档位 1~7；读不出返回 AC_READ_FAIL */
    private static int acWindRead() {
        Object dev = device(AC);
        if (dev == null) {
            return AC_READ_FAIL;
        }
        int s = src();
        String[] names = {"getAcWindLevel", "getWindLevel", "getAcWind"};
        Object[][] args = {
                new Object[]{Integer.valueOf(s)},
                new Object[]{}
        };
        for (String n : names) {
            for (Object[] a : args) {
                Method m = find(dev.getClass(), n, a.length);
                if (m == null) {
                    continue;
                }
                try {
                    Object r = m.invoke(dev, a);
                    if (r instanceof Number) {
                        int v = ((Number) r).intValue();
                        if (v >= 1 && v <= 7) {
                            return v;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return AC_READ_FAIL;
    }

    /** 空调按上/下：主驾温度 ±1℃；返回调节后的摄氏值，失败返回 AC_READ_FAIL */
    static int acTempStep(int delta) {
        int cur = acTempRead();
        // 读回来的不在 17~33 说明单位不是摄氏（或是华氏/带小数的放大值），信上次设置值
        if (cur == AC_READ_FAIL || cur < 17 || cur > 33) {
            cur = lastTemp;
        }
        cur = Math.max(17, Math.min(33, cur + delta));
        return acTemp("main", cur) ? cur : AC_READ_FAIL;
    }

    /** 空调按左/右：风量 ±1 档；返回调节后的档位，失败返回 AC_READ_FAIL */
    static int acWindStep(int delta) {
        int cur = acWindRead();
        if (cur == AC_READ_FAIL) {
            cur = lastWind;
        }
        cur = Math.max(1, Math.min(7, cur + delta));
        return acWind(cur) ? cur : AC_READ_FAIL;
    }

    /** 当前是否外循环；读不出返回 true（与 acCycleOut 读不到时的兜底一致） */
    static boolean acCycleNow() {
        Object dev = device(AC);
        if (dev == null) {
            return true;
        }
        try {
            Method m = find(dev.getClass(), "getAcCycleMode", 0);
            if (m == null) {
                return true;
            }
            return toInt(m.invoke(dev)) == constInt(AC, 1, "AC_CYCLEMODE_OUTLOOP");
        } catch (Throwable t) {
            return true;
        }
    }

    /** 循环模式：true=外循环 */
    static boolean acCycle(boolean out) {
        int m = constInt(AC, out ? 1 : 0,
                out ? "AC_CYCLEMODE_OUTLOOP" : "AC_CYCLEMODE_INLOOP");
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(m)},
                "setAcCycleMode"));
    }

    /** 按当前循环状态切换 */
    static boolean acCycleOut() {
        Object dev = device(AC);
        if (dev == null) {
            return done(false);
        }
        try {
            Method m = find(dev.getClass(), "getAcCycleMode", 0);
            if (m == null) {
                return acCycle(true);
            }
            int cur = toInt(m.invoke(dev));
            int outLoop = constInt(AC, 1, "AC_CYCLEMODE_OUTLOOP");
            return acCycle(cur != outLoop);
        } catch (Throwable t) {
            return acCycle(true);
        }
    }

    /** 出风模式：face/foot/defrost/facefoot/facefootdefrost/facedefrost/footdefrost */
    static boolean acWindMode(String key) {
        String suf;
        if ("face".equals(key)) {
            suf = "FACE";
        } else if ("foot".equals(key)) {
            suf = "FOOT";
        } else if ("defrost".equals(key)) {
            suf = "DEFROST";
        } else if ("facedefrost".equals(key)) {
            suf = "FACEDEFROST";
        } else if ("footdefrost".equals(key)) {
            suf = "FOOTDEFROST";
        } else if ("facefootdefrost".equals(key)) {
            suf = "FACEFOOTDEFROST";
        } else {
            suf = "FACEFOOT";
        }
        int m = constInt(AC, -1, "AC_WINDMODE_" + suf);
        if (m < 0) {
            return done(false);
        }
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(m)},
                "setAcWindMode"));
    }

    /** 除霜：front/rear + 开关 */
    static boolean acDefrost(boolean front, boolean on) {
        int area = constInt(AC, 0, front ? "AC_DEFROST_AREA_FRONT" : "AC_DEFROST_AREA_REAR");
        int st = constInt(AC, on ? 1 : 0,
                on ? "AC_DEFROST_STATE_ON" : "AC_DEFROST_STATE_OFF");
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(area),
                Integer.valueOf(st)}, "setAcDefrostState"));
    }

    /** 按当前除霜状态切换 */
    static boolean acDefrostToggle(boolean front) {
        Object dev = device(AC);
        if (dev == null) {
            return done(false);
        }
        try {
            Method m = find(dev.getClass(), "getAcDefrostState", 1);
            if (m == null) {
                return acDefrost(front, true);
            }
            int area = constInt(AC, 0, front ? "AC_DEFROST_AREA_FRONT" : "AC_DEFROST_AREA_REAR");
            int cur = toInt(m.invoke(dev, Integer.valueOf(area)));
            int onv = constInt(AC, 1, "AC_DEFROST_STATE_ON");
            return acDefrost(front, cur != onv);
        } catch (Throwable t) {
            return acDefrost(front, true);
        }
    }

    /** 驻车通风 */
    static boolean acVent(boolean on) {
        int st = constInt(AC, on ? 1 : 0,
                on ? "AC_VENTILATION_STATE_ON" : "AC_VENTILATION_STATE_OFF");
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(st)},
                "setAcVentilationState"));
    }

    /** 控制方式：auto/manual */
    static boolean acCtrlMode(boolean auto) {
        int m = constInt(AC, auto ? 0 : 1, auto ? "AC_CTRLMODE_AUTO" : "AC_CTRLMODE_MANUAL");
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(m)},
                "setAcControlMode"));
    }

    /** 双温区独立控制 */
    static boolean acSeparate(boolean on) {
        int m = constInt(AC, on ? 1 : 0,
                on ? "AC_TEMPCTRL_SEPARATE_ON" : "AC_TEMPCTRL_SEPARATE_OFF");
        return done(call(AC, new Object[]{Integer.valueOf(src()), Integer.valueOf(m)},
                "setAcTemperatureControlMode"));
    }

    // ---------------- 媒体 ----------------
    // 本 ROM 没有 BYDAutoMediaCenterDevice（framework.jar 里搜不到这个类），
    // 所以原来那个 {MEDIA, "controlMedia"} 的封装是死代码，删掉免得误导。
    // 媒体控制一律走 AudioManager.dispatchMediaKeyEvent（见 Actions.mediaPlayPause）。

    // ---------------- 车辆设置（BYDAutoSettingDevice 的官方 set 接口） ----------------

    /**
     * 设置域官方 {@code setXxx(int value)}：值多为 SET_ON / SET_OFF。
     *
     * <p>以前只要方法不抛异常就算成功，车机用 0x8000_000x 明确拒绝（没授权限、
     * 值越界、这台车没有该通道）时会「喊完成功其实没动」，这里按返回值判。
     */
    private static boolean setInt(String method, int value) {
        Integer rc = invoke(SETTING, new Object[]{Integer.valueOf(value)}, method);
        if (rc == null) {
            return false;
        }
        if (rc.intValue() < 0) {
            DpadAvcService.logStatic("设置域 " + method + "(" + value + ") 被拒绝: " + rc);
            return false;
        }
        return true;
    }

    private static boolean setOnOff(String method, boolean on) {
        int v = constInt(SETTING, on ? 1 : 0, on ? "SET_ON" : "SET_OFF");
        return setInt(method, v);
    }

    /** SOC 目标点，官方范围 15~70（混动车型） */
    static boolean socTarget(int pct) {
        return setInt("setSOCTarget", Math.max(15, Math.min(70, pct)));
    }

    // ---------------- 整车运行模式 / 保电（能量域 feature 通道） ----------------

    /**
     * 整车运行模式：ECONOMY / SPORT / NORMAL。
     *
     * <p>值必须取 SDK 常量 {@code ENERGY_OPERATION_ECONOMY(1)}、{@code _SPORT(2)}、
     * {@code _NORMAL(3)}。早期版本按 0/1/2 硬编码「运动=1、经济=2、正常=0」，
     * 实际效果是点经济变成运动、点正常无效 —— 这是「经济模式有问题」的根因。
     */
    static boolean operationMode(String which) {
        int v = constInt(ENERGY, Integer.MIN_VALUE, "ENERGY_OPERATION_" + which);
        if (v == Integer.MIN_VALUE) {
            DpadAvcService.logStatic("ENERGY_OPERATION_" + which + " 未在当前车机 SDK 中定义");
            return false;
        }
        DpadAvcService.logStatic("运行模式 " + which + " -> " + v);
        // 优先走设备方法 setOperationMode(int)：它内部把「对外常量」重映射成总线取值
        // （ECONOMY 1->2、SPORT 2->3、NORMAL 3->1）。直接写 ENERGY_OPERATION_MODE_SET
        // 用的是对外常量，等于把经济和运动对调、正常发成经济。
        Object dev = device(ENERGY);
        if (rcOk(invokeIntMethod(dev, "setOperationMode", v))) {
            return true;
        }
        if (feature(ENERGY, "ENERGY_OPERATION_MODE_SET", v)) {
            return true;
        }
        // 少数车型把写通道挂在设置域，兜底再试一次
        return featureStrict("ENERGY_OPERATION_MODE_SET", v);
    }

    /**
     * 保电模式：force=true 强制保电，false 智能保电。
     *
     * <p>走充电域的 SOC 保电开关：{@code SOC_SAVE_SWITCH_ON(2)} / {@code SOC_SAVE_SWITCH_OFF(1)}。
     * 优先调 {@code BYDAutoChargingDevice.setSocSaveSwitch(int)}（Di3.0 上就有），
     * 老固件没有该方法时退回 feature 写口。
     * 没有该 feature 的车型（纯电 / 老平台）返回 false，由调用方提示「本车不支持」。
     */
    static boolean socSave(boolean force) {
        int v = constInt(CHARGING, force ? 2 : 1,
                force ? "SOC_SAVE_SWITCH_ON" : "SOC_SAVE_SWITCH_OFF");
        DpadAvcService.logStatic("保电模式 " + (force ? "强制" : "智能") + " -> " + v);
        Object dev = device(CHARGING);
        if (dev == null) {
            hintOnce();
            return false;
        }
        Integer rc = invokeIntMethod(dev, "setSocSaveSwitch", v);
        if (rcOk(rc)) {
            return true;
        }
        if (rc == null) {
            // 老固件没这个方法，走通用开关注入
            return feature(CHARGING, "CHARGING_SOC_SAVE_SWITCH_SET", v)
                    || featureStrict("CHARGING_SOC_SAVE_SWITCH_SET", v);
        }
        return false;
    }

    /**
     * EV / HEV 驱动模式（混动车型）。
     *
     * <p>SDK 枚举：{@code ENERGY_MODE_EV=1}、{@code ENERGY_MODE_FORCE_EV=2}、
     * {@code ENERGY_MODE_HEV=3}（还有 FUEL=4 / KEEP=5，但 {@code setEnergyMode} 只收 1~3）。
     * 方法内部会再做一次「对外常量 -> 总线取值」的重映射（2 与 3 对调），
     * 所以这里**只传常量**，不要自己换算。
     *
     * <p>回读用 {@code getEnergyMode()}，它读的是「仪表显示模式」（ENERGY_MODE_INSTRUMENT），
     * 编码不一定等于我们写进去的常量，所以只作为「有没有变化」的参考，语义以仪表为准。
     */
    static boolean energyMode(int mode) {
        int v = Math.max(1, Math.min(3, mode));
        Object dev = device(ENERGY);
        if (dev == null) {
            hintOnce();
            return false;
        }
        Integer rc = invokeIntMethod(dev, "setEnergyMode", v);
        boolean ok = rcOk(rc);
        if (rc == null) {
            // 老固件没有这个方法：退回 feature 写口
            ok = feature(ENERGY, "ENERGY_MODE_SET", v);
        }
        Integer cur = callGetInt(ENERGY, "getEnergyMode");
        DpadAvcService.logStatic("EV/HEV 模式 " + energyModeLabel(v) + "(" + v + ") -> "
                + (ok ? "OK" : "失败") + (cur == null ? "" : "（回读 " + cur + "）"));
        return ok;
    }

    /** 当前 EV/HEV 模式（读仪表显示值；读不到返回 -1） */
    static int energyModeState() {
        Integer v = callGetInt(ENERGY, "getEnergyMode");
        return v == null ? -1 : v.intValue();
    }

    static String energyModeLabel(int v) {
        if (v == 1) {
            return "EV 纯电";
        }
        if (v == 2) {
            return "强制 EV";
        }
        if (v == 3) {
            return "HEV 混动";
        }
        return "模式 " + v;
    }

    /**
     * 当前保电状态：2 = 强制保电，1 = 智能保电，0 = 读不到 / 本车不支持。
     * 「切换保电」类指令靠它决定往哪边翻。
     */
    static int socSaveState() {
        Object dev = device(CHARGING);
        if (dev == null) {
            return 0;
        }
        Method m = find(dev.getClass(), "getSocSaveSwitch", 0);
        if (m == null) {
            return 0;
        }
        try {
            int v = toInt(m.invoke(dev));
            DpadAvcService.logStatic("当前保电状态 = " + v);
            return v;
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------- 舒适域（对标迪粉桌面的车控指令） ----------------
    // 这些功能的写通道都是 SDK 的 FeatureIds「_SET」项，值取自对应设备类的枚举常量；
    // 常量名改动的车型会退到默认值，失败只记日志 + toast，不会乱发。

    /** 开关型 feature 的通用写法：true/false -> 两个枚举常量名 */
    private static boolean featureOnOff(String dev, String feat, boolean on,
                                        String onName, String offName, int defOn, int defOff) {
        int v = on ? constInt(dev, defOn, onName) : constInt(dev, defOff, offName);
        if (feature(dev, feat, v)) {
            return true;
        }
        return featureStrict(feat, v);
    }

    /** 手机无线充电 开/关（充电域：CHARGE_WIRELESS_CHARGING_ON=1 / OFF=2） */
    static boolean wirelessCharge(boolean on) {
        return featureOnOff(CHARGING, "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET", on,
                "CHARGE_WIRELESS_CHARGING_ON", "CHARGE_WIRELESS_CHARGING_OFF", 1, 2);
    }

    /** 日行灯 开/关（灯光域：DAY_RUNNING_LIGHT_ON=1 / OFF=2） */
    static boolean dayRunningLight(boolean on) {
        int v = constInt(LIGHT, on ? 1 : 2,
                on ? "DAY_RUNNING_LIGHT_ON" : "DAY_RUNNING_LIGHT_OFF");
        // 设备方法 setDayTimeLightState 写的就是同一个 feature，但自带 0~2 值域校验
        if (callOk(LIGHT, new Object[]{Integer.valueOf(v)}, "setDayTimeLightState")) {
            return true;
        }
        return featureOnOff(LIGHT, "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE_SET", on,
                "DAY_RUNNING_LIGHT_ON", "DAY_RUNNING_LIGHT_OFF", 1, 2);
    }

    /** 引擎模拟（低速行人提示音）开/关（发动机域：ON=1 / OFF=0） */
    static boolean engineVoice(boolean on) {
        int v = on ? constInt(ENGINE, 1, "ENGINE_VOICE_SIMULATOR_ON")
                : constInt(ENGINE, 0, "ENGINE_VOICE_SIMULATOR_OFF");
        if (callOk(ENGINE, new Object[]{Integer.valueOf(v)}, "setEngineVoiceSimulatorState")) {
            return true;
        }
        return featureOnOff(ENGINE, "ENGINE_VOICE_SIMULATOR_STATE_SET", on,
                "ENGINE_VOICE_SIMULATOR_ON", "ENGINE_VOICE_SIMULATOR_OFF", 1, 0);
    }

    /** 氛围灯音乐律动 开/关 */
    static boolean lightRhythm(boolean on) {
        return feature(LIGHT, "LIGHT_MUSIC_RHYTHM_MODE_SET", on ? 1 : 0)
                || featureStrict("LIGHT_MUSIC_RHYTHM_MODE_SET", on ? 1 : 0);
    }

    // ---------------- 天窗 / 遮阳帘 ----------------
    // 老实现写的是**只读** id（BODYWORK_MOON_ROOF_OPEN_PERCENT / _SUNSHADE_PANEL_PERCENT），
    // 总线下发后返回 0、车上一动不动。写口是 ..._SET，且天窗的百分比还有值域限制
    // （0 或 21~100，1~20 会被 -2147482645 拦掉）。这里改走设备方法，语义最干净。

    /** 天窗：true 打开 / false 关闭（voiceCtlMoonRoof：1=开 2=关） */
    static boolean moonRoof(boolean open) {
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(open ? 1 : 2)}, "voiceCtlMoonRoof");
        if (!ok) {
            // 部分车型没有语音通道，退回百分比：开=100、关=0（绝不能发 1~20）
            ok = callOk(BODY, new Object[]{Integer.valueOf(open ? 100 : 0)}, "setMoonRoofState");
        }
        DpadAvcService.logStatic("天窗 " + (open ? "开" : "关") + " -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 天窗起翘透气（voiceCtlMoonRoof 5=VENTILATE，实车是起翘不是平移） */
    static boolean moonRoofVent() {
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(5)}, "voiceCtlMoonRoof");
        if (!ok) {
            ok = callOk(BODY, new Object[]{Integer.valueOf(30)}, "setMoonRoofState");
        }
        DpadAvcService.logStatic("天窗 透气 -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 天窗开度百分比：0=关，21~100=开度，其余夹到最近合法值 */
    static boolean moonRoofPercent(int pct) {
        int v = pct <= 0 ? 0 : Math.max(21, Math.min(100, pct));
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(v)}, "setMoonRoofState");
        DpadAvcService.logStatic("天窗开度 " + v + "% -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 遮阳帘：true 收起（=打开透光）/ false 展开（=遮阳） */
    static boolean sunshade(boolean open) {
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(open ? 1 : 2)}, "voiceCtlSunshadePanel");
        if (!ok) {
            ok = callOk(BODY, new Object[]{Integer.valueOf(open ? 100 : 0)}, "setSunshadeState");
        }
        DpadAvcService.logStatic("遮阳帘 " + (open ? "收起" : "展开") + " -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 遮阳帘开度：0=全展开 100=全收起 */
    static boolean sunshadePercent(int pct) {
        int v = Math.max(0, Math.min(100, pct));
        boolean ok = callOk(BODY, new Object[]{Integer.valueOf(v)}, "setSunshadeState");
        DpadAvcService.logStatic("遮阳帘开度 " + v + "% -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    // ---------------- 车窗百分比（目标位置） ----------------
    // 车窗**没有**百分比设备方法：setBodyWindowCtrlState 只收 0~5 离散档
    // （1 全开 / 2 关 / 3 停 / 4 半开 / 5 透气）。
    // 但 FeatureIds 里每个窗都有一个「目标位置」写口 BODYWORK_*_WINDOW_TARGET_POSITION_SET
    // （CanFD 平台才给真实 id，非 CanFD 复用了一个无关常量），并且四个都在 BodyworkMap 白名单里。
    // 所以百分比只能走 feature 直写，值域按 0~100 传，是否真按百分比动要上车实测。

    /** 车窗目标位置 feature 名：1 主驾 / 2 副驾 / 3 左后 / 4 右后 */
    private static String windowPosFeature(int area) {
        switch (area) {
            case 2:
                return "BODYWORK_RF_WINDOW_TARGET_POSITION_SET";
            case 3:
                return "BODYWORK_LR_WINDOW_TARGET_POSITION_SET";
            case 4:
                return "BODYWORK_RR_WINDOW_TARGET_POSITION_SET";
            default:
                return "BODYWORK_LF_WINDOW_TARGET_POSITION_SET";
        }
    }

    /** 这个窗支不支持「目标位置百分比」：常量存在 + 在本域白名单里 */
    static boolean windowPercentSupported(int area) {
        int id = featId(windowPosFeature(area), Integer.MIN_VALUE);
        if (id == Integer.MIN_VALUE) {
            return false;
        }
        Boolean ok = whitelisted(BODY, id);
        return ok != null && ok.booleanValue();
    }

    /** 车窗开到指定百分比（0~100）；写的是 TARGET_POSITION_SET，写完回读实际开度 */
    static boolean windowPercent(int area, int pct) {
        int v = Math.max(0, Math.min(100, pct));
        boolean ok = feature(BODY, windowPosFeature(area), v);
        Integer cur = null;
        Object dev = device(BODY);
        if (dev != null) {
            Method m = find(dev.getClass(), "getWindowOpenPercent", 1);
            if (m != null) {
                try {
                    cur = Integer.valueOf(toInt(m.invoke(dev, Integer.valueOf(area))));
                } catch (Throwable ignored) {
                }
            }
        }
        DpadAvcService.logStatic("车窗" + area + " 目标位置 " + v + "% -> " + (ok ? "OK" : "失败")
                + (cur == null ? "" : "（回读开度 " + cur + "%）"));
        return ok;
    }

    // ---------------- 氛围灯（设置域，不是灯光域！） ----------------
    // BYDAutoLightDevice 里没有任何 IAL 方法；氛围灯在 Setting 域，
    // 而且颜色/亮度/区域三个老 id 全是只读 id。亮度真值域是 0~5（SDK 内部 +1 写 1~6）。

    /** 氛围灯颜色 0~31（0=无效/最暗，1 冰蓝 2 冷白 3 暖白 4 橙红 5 正红 6 紫红 7 深蓝，31=自定义） */
    static boolean ialColor(int color) {
        int v = Math.max(0, Math.min(31, color));
        boolean ok = callOk(SETTING, new Object[]{Integer.valueOf(v)}, "setIALColor");
        DpadAvcService.logStatic("氛围灯颜色 " + v + " -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 氛围灯亮度 0~5（0 最暗；SDK 没有「关灯」独立开关，关就是 0） */
    static boolean ialBrightness(int level) {
        int v = Math.max(0, Math.min(5, level));
        boolean ok = callOk(SETTING, new Object[]{Integer.valueOf(v)}, "setIALBrightness");
        Integer cur = callGetInt(SETTING, "getIALBrightness");
        DpadAvcService.logStatic("氛围灯亮度 " + v + " -> " + (ok ? "OK" : "失败")
                + (cur == null ? "" : "（回读 " + cur + "）"));
        return ok;
    }

    /** 氛围灯区域：1 前排 / 2 后排 / 3 全车 */
    static boolean ialArea(int area) {
        int v = Math.max(1, Math.min(3, area));
        return callOk(SETTING, new Object[]{Integer.valueOf(v)}, "setIALArea");
    }

    // ---------------- 电动尾门 ----------------
    // SET_CAR_BACK_DOOR_ELECTRIC_MODE_SET 是「电动尾门模式」配置位，改它尾门不会动；
    // 真正的开关门动作是 voiceCtlBackDoor：1 开 / 2 停 / 3 关。

    /** 开关后备箱：true 开 / false 关 */
    static boolean backDoor(boolean open) {
        boolean ok = callOk(SETTING, new Object[]{Integer.valueOf(open ? 1 : 3)}, "voiceCtlBackDoor");
        DpadAvcService.logStatic("后备箱 " + (open ? "开" : "关") + " -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 后备箱暂停（电动尾门开到一半停止/反向） */
    static boolean backDoorStop() {
        return callOk(SETTING, new Object[]{Integer.valueOf(2)}, "voiceCtlBackDoor");
    }

    /** 尾门开启高度 15~100（百分比） */
    static boolean backDoorHeight(int pct) {
        int v = Math.max(15, Math.min(100, pct));
        return callOk(SETTING, new Object[]{Integer.valueOf(v)}, "setBackDoorOpenedHeight");
    }

    // ---------------- 陡坡缓降 HDC（ADAS 域） ----------------
    // BYDAutoADASDevice.setHDCState(int)：1=开 0=关（SDK 内部转成 HAL 的 1=ON / 2=OFF）。
    // 状态读 getHDCState()：0 关 / 1 开 / 2 无效；hasFeature("HDC") 1=有、0=没有、65535=链路异常。

    /** 陡坡缓降：返回 false 表示本车没有该通道 */
    static boolean hdc(boolean on) {
        Object dev = device(ADAS);
        if (dev == null) {
            DpadAvcService.logStatic("陡坡缓降：ADAS 设备不可用");
            return false;
        }
        Integer rc = invokeIntMethod(dev, "setHDCState", on ? 1 : 0);
        if (!rcOk(rc)) {
            // 老固件没有这个方法：退回 feature 写口
            if (!feature(ADAS, "ADAS_CMD_HDC_SWITCH_SET", on ? 1 : 0)) {
                DpadAvcService.logStatic("陡坡缓降：本车没有 HDC 通道");
                return false;
            }
        }
        int st = hdcState();
        DpadAvcService.logStatic("陡坡缓降 " + (on ? "开" : "关") + " -> "
                + (st < 0 ? "已发送（读不到状态）" : "回读 " + st));
        return true;
    }

    /** HDC 状态：1 开 / 0 关 / 2 无效 / -1 读不到 */
    static int hdcState() {
        Object dev = device(ADAS);
        if (dev == null) {
            return -1;
        }
        Method m = find(dev.getClass(), "getHDCState", 0);
        if (m == null) {
            return -1;
        }
        try {
            return toInt(m.invoke(dev));
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 本车是否有陡坡缓降（hasFeature("HDC")：1 有 / 0 没有 / 65535 未知） */
    static boolean hdcSupported() {
        Object dev = device(ADAS);
        if (dev == null) {
            return false;
        }
        Method m = find(dev.getClass(), "hasFeature", 1);
        if (m == null || m.getParameterTypes()[0] != String.class) {
            return false;
        }
        try {
            return toInt(m.invoke(dev, "HDC")) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 里程 1 / 2 清零（仪表域，值 1 触发） */
    static boolean clearMileage(int which) {
        // 设备方法 resetMileage(target, 1)：target 1=里程1、2=里程2、3=近50km平均能耗
        boolean ok = callOk(INSTRUMENT,
                new Object[]{Integer.valueOf(which), Integer.valueOf(1)}, "resetMileage");
        if (!ok) {
            String f = which == 2 ? "INSTRUMENT_CLEAR_MILEAGE2_SET" : "INSTRUMENT_CLEAR_MILEAGE1_SET";
            ok = feature(INSTRUMENT, f, 1);
        }
        DpadAvcService.logStatic("里程" + which + " 清零 -> " + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 仪表背光亮度 1~22 */
    static boolean instrumentBright(int level) {
        int v = Math.max(1, Math.min(22, level));
        // 自动模式(1) / 联动模式(2) 打开时，手动亮度会被车控域忽略（夜里被自动压暗就是这个）。
        // 所以先把手动权要回来，再写亮度。
        callOk(INSTRUMENT, new Object[]{Integer.valueOf(1), Integer.valueOf(0)}, "setBacklightModeState");
        callOk(INSTRUMENT, new Object[]{Integer.valueOf(2), Integer.valueOf(0)}, "setBacklightModeState");
        boolean ok = callOk(INSTRUMENT, new Object[]{Integer.valueOf(v)}, "setBacklightBrightness");
        if (!ok) {
            ok = feature(INSTRUMENT, "INSTRUMENT_BACKLIGHT_BRIGHTNESS_SET", v);
        }
        Integer cur = callGetInt(INSTRUMENT, "getBacklightBrightness");
        DpadAvcService.logStatic("仪表亮度 " + v + " -> " + (ok ? "OK" : "失败")
                + (cur == null ? "" : "（回读 " + cur + "）"));
        return ok;
    }

    // ---------------- 座椅通风 / 加热（设置域，两参数设备方法） ----------------
    // 老代码拼的 AC_MAIN_DRIVE_SEAT_HEATING_LEVEL_SET 等 8 个常量在本 ROM 里**根本不存在**，
    // 永远走不到下发；AC 域也没有座椅控制（只有只读能力上报）。真值在 Setting 域：
    //   setSeatHeatingState / setSeatVentilatingState(seatID 1..4, state)
    //   state 没有 0！1=关 2=一档 3=二档 4=三档（主驾另有 5/6 两个扩展位）
    // 所以 UI 的 0~3 档要整体 +1。

    /** UI 档位 0~3 -> SDK state 1~4 */
    private static int seatState(int level) {
        return Math.max(0, Math.min(3, level)) + 1;
    }

    /** 座椅通风档位：0 = 关，1~3 档 */
    static boolean seatVentilate(int area, int level) {
        int st = seatState(level);
        boolean ok = callOk(SETTING,
                new Object[]{Integer.valueOf(area), Integer.valueOf(st)}, "setSeatVentilatingState");
        Integer cur = null;
        Object dev = device(SETTING);
        if (dev != null) {
            Method m = find(dev.getClass(), "getSeatVentilatingState", 1);
            if (m != null) {
                try {
                    cur = Integer.valueOf(toInt(m.invoke(dev, Integer.valueOf(area))));
                } catch (Throwable ignored) {
                }
            }
        }
        DpadAvcService.logStatic("座椅通风 area=" + area + " 档=" + level + "(" + st + ") -> "
                + (ok ? "OK" : "失败") + (cur == null ? "" : "（回读 " + cur + "）"));
        return ok;
    }

    /** 座椅加热档位：0 = 关，1~3 档 */
    static boolean seatHeat(int area, int level) {
        int st = seatState(level);
        boolean ok = callOk(SETTING,
                new Object[]{Integer.valueOf(area), Integer.valueOf(st)}, "setSeatHeatingState");
        DpadAvcService.logStatic("座椅加热 area=" + area + " 档=" + level + "(" + st + ") -> "
                + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 本车有没有座椅加热/通风（hasFeature 返回 1/2/3 表示有，0 没有，65535 未知） */
    static boolean seatHeatVentSupported() {
        Object dev = device(SETTING);
        if (dev == null) {
            return false;
        }
        Method m = find(dev.getClass(), "hasFeature", 1);
        if (m == null || m.getParameterTypes()[0] != String.class) {
            return false;
        }
        try {
            int r = toInt(m.invoke(dev, "SeatHeatingAndVentilating"));
            return r == 1 || r == 2 || r == 3;
        } catch (Throwable t) {
            return false;
        }
    }
    /** 座椅按摩 开/关（设置域；开=波浪模式，关=CLOSE） */
    static boolean seatMassage(int area, boolean on) {
        String f;
        switch (area) {
            case 1:
                f = "SET_FRONT_LEFT_SEAT_MASSAGE_MODE_SET";
                break;
            case 2:
                f = "SET_FRONT_RIGHT_SEAT_MASSAGE_MODE_SET";
                break;
            case 3:
                f = "SET_REAR_LEFT_SEAT_MASSAGE_MODE_SET";
                break;
            default:
                f = "SET_REAR_RIGHT_SEAT_MASSAGE_MODE_SET";
                break;
        }
        int v = on ? constInt(SETTING, 2, "MASSAGE_MODE_WAVE")
                : constInt(SETTING, 1, "MASSAGE_MODE_CLOSE");
        boolean ok = feature(SETTING, f, v) || featureStrict(f, v);
        DpadAvcService.logStatic("座椅按摩 area=" + area + " " + (on ? "开" : "关") + " -> "
                + (ok ? "OK" : "失败"));
        return ok;
    }

    /** 能量回馈强度：true=标准，false=较大 */
    static boolean energyFeedback(boolean standard) {
        int v = constInt(SETTING, standard ? 1 : 2,
                standard ? "SET_DR_ENERGY_FB_STANDARD" : "SET_DR_ENERGY_FB_LARGE");
        boolean ok = setInt("setEnergyFeedback", v);
        // SDK 没给 1/2 的语义枚举，回读一次写进日志，方便在车上一眼确认哪边是「标准」
        Integer cur = callGetInt(SETTING, "getEnergyFeedback");
        DpadAvcService.logStatic("能量回馈 " + (standard ? "标准" : "较大") + " -> "
                + (ok ? "OK" : "失败") + (cur == null ? "" : "（回读 " + cur + "）"));
        return ok;
    }

    /**
     * 转向助力的 1/2 语义。SDK 里**没有** SET_DR_ST_ASSIS_COMFORT / _SPORT 这类常量，
     * 也没给枚举，所以先用「1=舒适、2=运动」，靠回读自动纠正一次（见 steerAssis）。
     */
    private static int steerComfort = 1;
    private static int steerSport = 2;

    private static boolean writeSteer(int v) {
        Integer rc = invoke(SETTING, new Object[]{Integer.valueOf(v)}, "setSteerAssis");
        return rc != null && rc.intValue() >= 0;
    }

    /**
     * 转向助力：true=舒适，false=运动。
     *
     * <p>通道本身是对的（{@code setSteerAssis} 只收 1/2），但 1/2 谁是舒适 SDK 没写。
     * 所以写完立刻 {@code getSteerAssis()} 回读：如果车机没变成我们写的值，说明语义反了，
     * 立刻改发另一个值并记住正确映射 —— 用户第一次点就能拿到想要的手感，
     * 日志里也会写清楚这台车到底是 1=舒适 还是 2=舒适。
     */
    static boolean steerAssis(boolean comfort) {
        int want = comfort ? steerComfort : steerSport;
        boolean ok = writeSteer(want);
        Integer cur = callGetInt(SETTING, "getSteerAssis");
        if (ok && cur != null && cur.intValue() != want) {
            int alt = want == 1 ? 2 : 1;
            DpadAvcService.logStatic("转向助力：写 " + want + " 后回读 " + cur + "，改发 " + alt);
            if (writeSteer(alt)) {
                Integer cur2 = callGetInt(SETTING, "getSteerAssis");
                if (cur2 != null && cur2.intValue() == alt) {
                    // 记住正确映射，下次直接发对的那个值
                    if (comfort) {
                        steerComfort = alt;
                        steerSport = want;
                    } else {
                        steerSport = alt;
                        steerComfort = want;
                    }
                    cur = cur2;
                }
            }
        }
        DpadAvcService.logStatic("转向助力 " + (comfort ? "舒适" : "运动") + " -> "
                + (ok ? "OK" : "失败") + (cur == null ? "" : "（回读 " + cur
                + "，本车 " + steerComfort + "=舒适 " + steerSport + "=运动）"));
        return ok;
    }

    /** 空调自动模式：true=经济，false=舒适 */
    static boolean acAutoAir(boolean economy) {
        int v = constInt(SETTING, economy ? 1 : 2,
                economy ? "SET_AC_AUTO_AIR_ECONOMY" : "SET_AC_AUTO_AIR_COMFORT");
        return setInt("setACAutoAir", v);
    }

    /** 开锁方式：true=四门，false=仅驾驶员侧 */
    static boolean lockOff(boolean allDoors) {
        int v = constInt(SETTING, allDoors ? 1 : 2,
                allDoors ? "SET_CAR_LOCK_OFF_4DOORS" : "SET_CAR_LOCK_OFF_DR_SIDE");
        return setInt("setLockOff", v);
    }

    /** 回家 / 离家照明延时，0 表示关闭，其余 10~60 秒 */
    static boolean lightDelay(boolean backHome, int sec) {
        int v = sec <= 0 ? 0 : Math.max(10, Math.min(60, sec / 10 * 10));
        return setInt(backHome ? "setBackHomeLightDelayValue" : "setLeftHomeLightDelayValue", v);
    }

    /** 开关型设置项：界面与指令都用这里的名字 */
    static final String[][] SET_SWITCH = {
            {"蓝牙降风", "setACBTWind"},
            {"隧道内循环", "setACTunnelCycle"},
            {"驻车内循环", "setACPauseCycle"},
            {"PM2.5上电检测", "setPM25Power"},
            {"PM2.5开门检测", "setPM25SwitchCheck"},
            {"PM2.5定时检测", "setPM25TimeCheck"},
            {"充电口防盗", "setChargingPort"},
            {"超速闭锁", "setOverspeedLock"},
            {"锁车升窗", "setLockCarRiseWindow"},
            {"遥控升窗", "setRemoteControlUpwindowState"},
            {"遥控降窗", "setRemoteControlDownwindowState"},
            {"微动闭锁升窗", "setMicroSwitchLockWindowState"},
            {"微动解锁降窗", "setMicroSwitchUnlockWindowState"},
            {"后视镜随动", "setAutoExternalRearMirrorFollowUpSwitch"},
            {"倒车后视镜翻转", "setRearViewMirrorFlip"},
            {"座椅自动回位", "setDriverSeatAutoReturn"},
            {"方向盘自动回位", "setSteerPositionAutoReturn"},
            {"尾门电动", "setBackDoorElectricMode"},
    };

    static String setSwitchLabel(String name) {
        return name;
    }

    static boolean hasSwitch(String name) {
        for (String[] s : SET_SWITCH) {
            if (s[0].equals(name)) {
                return true;
            }
        }
        return false;
    }

    static boolean setSwitch(String name, boolean on) {
        for (String[] s : SET_SWITCH) {
            if (s[0].equals(name)) {
                return setOnOff(s[1], on);
            }
        }
        return done(false);
    }

    // ---------------- 私有 feature 通道 ----------------

    static final String FEATURE_IDS = "android.hardware.bydauto.BYDAutoFeatureIds";
    static final String EVENT_VALUE = "android.hardware.bydauto.BYDAutoEventValue";

    /**
     * 通用 feature 写入：device.set(new int[]{featureId}, BYDAutoEventValue)。
     * 这是官方 SDK 的内部通用写口，featureId 常量名由 {@link #FEATURE_IDS} 反射读取，
     * 因此不用硬编码数值，跨车型沿用 SDK 自己的映射。
     *
     * <p>坑（Di3.0 13.1.22 实测）：{@code AbsBYDAutoDevice.set(int[], BYDAutoEventValue)}
     * 在 featureIds 长度为 1 时只认<b>单值</b>字段 —— 依次看 {@code intValue}、
     * {@code doubleValue}、{@code bufferDataValue}，都不满足就返回 -2147482648
     * (0x8000_0008) 并且**根本不下发**。老代码只填了 {@code intArrayValue}，
     * 于是所有走这里的车控（保电、运行模式、氛围灯、尾门……）都是「日志说成功、
     * 车上没反应」。这里改成优先填 {@code intValue}，并按返回值判成败。
     *
     * @param devCls 设备类，车身用 BODY，其余多走 SETTING
     * @param name   feature 常量名，如 SET_CAR_CTRL_WINDOW
     */
    static boolean feature(String devCls, String name, int value) {
        int id = featId(name, Integer.MIN_VALUE);
        if (id == Integer.MIN_VALUE) {
            DpadAvcService.logStatic("feature " + name + " 未在当前车机 SDK 中定义");
            return false;
        }
        Object dev = device(devCls);
        if (dev == null) {
            hintOnce();
            return false;
        }
        try {
            Class<?> evCls = Class.forName(EVENT_VALUE);
            Object ev = evCls.newInstance();
            boolean scalar = true;
            try {
                evCls.getField("intValue").setInt(ev, value);
            } catch (Throwable noField) {
                // 极老固件的 BYDAutoEventValue 没有 intValue，退回数组字段
                evCls.getField("intArrayValue").set(ev, new int[]{value});
                scalar = false;
            }
            Method m = dev.getClass().getMethod("set", int[].class, evCls);
            Object r = m.invoke(dev, new int[]{id}, ev);
            int rc = toInt(r);
            DpadAvcService.logStatic("feature " + name + "(" + id + ")=" + value
                    + " via " + simple(devCls) + (scalar ? "" : " [array]") + " -> " + rc);
            if (rc >= 0) {
                return true;
            }
            DpadAvcService.logStatic("feature " + name + " 被拒绝 rc=" + rc
                    + "（-2147482648=不支持/无权限，-2147482645=值非法）");
            return false;
        } catch (Throwable t) {
            DpadAvcService.logStatic("feature " + name + " failed: " + cause(t));
            return false;
        }
    }

    /** 常用私有 feature 别名：名称 -> {设备, feature 常量} */
    static final String[][] FEATURES = {
            {"车窗", SETTING, "SET_CAR_CTRL_WINDOW"},
            // 注意这三条原来写的是**只读** id（下发后返回 0、车上不动），必须以 _SET 结尾
            {"天窗", BODY, "BODYWORK_MOON_ROOF_OPEN_PERCENT_SET"},
            {"遮阳帘", BODY, "BODYWORK_SUNSHADE_PANEL_PERCENT_SET"},
            {"尾门高度", SETTING, "SET_BACK_DOOR_OPEN_HEIGHT"},
            // 氛围灯在设置域（灯光域没有 IAL 方法）；亮度走 feature 时要自己 +1（总线 1~6）
            {"氛围灯颜色", SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_COLOR_SET"},
            {"氛围灯亮度", SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_BRIGHTNESS_SET"},
            {"氛围灯区域", SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_AREA_SET"},
            {"运行模式", ENERGY, "ENERGY_OPERATION_MODE_SET"},
            {"路面模式", ENERGY, "ENERGY_ROAD_SURFACE_MODE"},
    };

    /**
     * 列出当前车机 BYDAutoFeatureIds 里的全部常量（名字 -> 值）。
     * 「车控功能清单」页用它把"这台车还能控什么"直接摆出来，不用靠猜常量名。
     */
    static List<String[]> features() {
        List<String[]> cached = FEAT_CACHE;
        if (cached != null) {
            return cached;
        }
        List<String[]> out = new ArrayList<String[]>();
        try {
            Class<?> c = Class.forName(FEATURE_IDS);
            for (Field f : c.getFields()) {
                if (f.getType() != int.class) {
                    continue;
                }
                try {
                    out.add(new String[]{f.getName(), String.valueOf(f.getInt(null))});
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            DpadAvcService.logStatic("features 读取失败: " + cause(t));
        }
        java.util.Collections.sort(out, new java.util.Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return a[0].compareTo(b[0]);
            }
        });
        FEAT_CACHE = out;
        return out;
    }

    /**
     * 功能常量清单缓存。这台车有 3000+ 个字段，反射一遍几十毫秒，
     * 以前每次进「车控功能清单」页都重跑一次，配合整页渲染就是卡顿的来源。
     */
    private static volatile List<String[]> FEAT_CACHE;

    /**
     * 严格版 feature 写入（给「车控:常量名=值」用）：
     * 常量不存在 / 设备缺失 / 抛异常都返回 false，依次试 设置 -> 车身 -> 能量 三个设备。
     */
    static boolean featureStrict(String name, int value) {
        int id = featId(name, Integer.MIN_VALUE);
        if (id == Integer.MIN_VALUE) {
            DpadAvcService.logStatic("车控 " + name + " 不在本车 BYDAutoFeatureIds 里");
            return false;
        }
        String[] devices = {CHARGING, SETTING, BODY, ENERGY, AC, LIGHT, INSTRUMENT, ENGINE};
        for (String cls : devices) {
            Object dev = device(cls);
            if (dev == null) {
                continue;
            }
            try {
                Class<?> evCls = Class.forName(EVENT_VALUE);
                Object ev = evCls.newInstance();
                try {
                    evCls.getField("intValue").setInt(ev, value);
                } catch (Throwable noField) {
                    evCls.getField("intArrayValue").set(ev, new int[]{value});
                }
                Method m = dev.getClass().getMethod("set", int[].class, evCls);
                Object r = m.invoke(dev, new int[]{id}, ev);
                int rc = toInt(r);
                DpadAvcService.logStatic("车控 " + name + "(" + id + ")=" + value
                        + " via " + simple(cls) + " -> " + rc);
                if (rc >= 0) {
                    return true;
                }
            } catch (Throwable t) {
                DpadAvcService.logStatic("车控 " + name + " via " + simple(cls) + " 失败: " + cause(t));
            }
        }
        return false;
    }

    /** 按别名写 feature；未知别名返回 false（由调用方决定是否算「不认识」） */
    static boolean featureByName(String alias, int value) {
        for (String[] f : FEATURES) {
            if (f[0].equals(alias)) {
                return feature(f[1], f[2], value);
            }
        }
        return false;
    }

    static boolean hasFeatureAlias(String alias) {
        for (String[] f : FEATURES) {
            if (f[0].equals(alias)) {
                return true;
            }
        }
        return false;
    }

    // ---------------- 日夜模式（外观「跟随系统」用） ----------------

    private static String nightHit = "";
    private static int nightVal = -1;
    private static long nightAt = 0L;

    /** 上一轮命中的 getter 名，空串表示这台车的 SDK 没提供 */
    static String nightMethod() {
        return nightHit;
    }

    /**
     * 读车机日夜模式：在 SETTING / LIGHT / SPECIAL 里找无参 getter
     * （getDayNightMode、isNightMode 之类），0=日间 1=夜间 -1=读不到。
     *
     * <p>结果缓存 5 秒：重建界面时会被问好几次，反射不该反复跑。
     */
    static int nightMode() {
        long now = System.currentTimeMillis();
        if (nightAt > 0 && now - nightAt < 5000L) {
            return nightVal;
        }
        String[] devs = {SETTING, LIGHT, SPECIAL};
        String[] names = {"getDayNightMode", "getDayNight", "isNightMode", "getNightMode",
                "isNight", "getDayNightState", "getDayNightStatus", "getDisplayMode"};
        int v = -1;
        String hit = "";
        for (String cls : devs) {
            Object dev = device(cls);
            if (dev == null) {
                continue;
            }
            for (String name : names) {
                try {
                    Method m = dev.getClass().getMethod(name);
                    if (m.getParameterTypes().length != 0) {
                        continue;
                    }
                    Object r = m.invoke(dev);
                    int n = -1;
                    if (r instanceof Boolean) {
                        n = ((Boolean) r).booleanValue() ? 1 : 0;
                    } else if (r instanceof Integer) {
                        n = ((Integer) r).intValue();
                    } else if (r instanceof Number) {
                        n = ((Number) r).intValue();
                    }
                    if (n == 0 || n == 1) {
                        v = n;
                        hit = simple(cls) + "." + name;
                        break;
                    }
                } catch (Throwable ignored) {
                    // 没这个方法 / 没权限 / 返回值看不懂，继续试下一个
                }
            }
            if (v >= 0) {
                break;
            }
        }
        nightHit = hit;
        nightVal = v;
        nightAt = now;
        return v;
    }

    // ---------------- 探测 ----------------

    /**
     * 本模块实际依赖的 SDK 契约：{设备类, 方法, 参数个数, 说明}。
     * 这份表与 {@code tools/verify_carcontrol.py} 的静态校验是同一套口径，
     * 车机上「设置 → 工具 → 车控能力探测」会把缺失项直接列出来。
     */
    private static final Object[][] CONTRACT = {
            {AC, "start", 1, "空调开"},
            {AC, "stop", 1, "空调关"},
            {AC, "startRearAc", 1, "后空调开"},
            {AC, "stopRearAc", 1, "后空调关"},
            {AC, "setAcWindLevel", 2, "风量"},
            {AC, "setAcTemperature", 4, "温度"},
            {AC, "setAcWindMode", 2, "风向"},
            {AC, "setAcCycleMode", 2, "内外循环"},
            {AC, "setAcDefrostState", 3, "除霜"},
            {AC, "setAcVentilationState", 2, "换气"},
            {AC, "setAcControlMode", 2, "自动/手动"},
            {AC, "setAcTemperatureControlMode", 2, "双温区"},
            {BODY, "setBodyWindowCtrlState", 2, "单窗"},
            {BODY, "setAllWindowState", 4, "四窗"},
            {BODY, "voiceCtlMoonRoof", 1, "天窗开关"},
            {BODY, "setMoonRoofState", 1, "天窗开度"},
            {BODY, "voiceCtlSunshadePanel", 1, "遮阳帘开关"},
            {BODY, "setSunshadeState", 1, "遮阳帘开度"},
            {SETTING, "setDoorLock", 1, "门锁"},
            {SETTING, "setSteerAssis", 1, "转向助力"},
            {SETTING, "setEnergyFeedback", 1, "能量回馈"},
            {SETTING, "setSOCTarget", 1, "SOC 目标"},
            {SETTING, "setSeatHeatingState", 2, "座椅加热"},
            {SETTING, "setSeatVentilatingState", 2, "座椅通风"},
            {SETTING, "voiceCtlBackDoor", 1, "后备箱开关"},
            {SETTING, "setBackDoorOpenedHeight", 1, "后备箱高度"},
            {SETTING, "setIALColor", 1, "氛围灯颜色"},
            {SETTING, "setIALBrightness", 1, "氛围灯亮度"},
            {SETTING, "setIALArea", 1, "氛围灯区域"},
            {INSTRUMENT, "resetMileage", 2, "里程清零"},
            {INSTRUMENT, "setBacklightBrightness", 1, "仪表亮度"},
            {INSTRUMENT, "setBacklightModeState", 2, "仪表亮度模式"},
            {CHARGING, "setSocSaveSwitch", 1, "保电开关"},
            {ENERGY, "setOperationMode", 1, "运行模式"},
            {ENERGY, "setEnergyMode", 1, "EV / HEV 切换"},
            {ENERGY, "getEnergyMode", 0, "EV / HEV 回读"},
            {ADAS, "setHDCState", 1, "陡坡缓降"},
            {LIGHT, "setDayTimeLightState", 1, "日行灯"},
            {ENGINE, "setEngineVoiceSimulatorState", 1, "引擎模拟"},
    };

    /**
     * 我们通过 feature 通道直接写的常量（{设备类, 常量名}）。
     * 除了要存在于 BYDAutoFeatureIds，还必须在 BYDAutoDeviceFeaturesMap 白名单里，
     * 否则 AbsBYDAutoDevice.set 会以 0x80000008 直接拒掉、根本不下发。
     */
    private static final Object[][] WRITE_FEATURE_DEVICES = {
            {SETTING, "SET_CAR_CTRL_WINDOW"},
            {BODY, "BODYWORK_MOON_ROOF_OPEN_PERCENT_SET"},
            {BODY, "BODYWORK_SUNSHADE_PANEL_PERCENT_SET"},
            {BODY, "BODYWORK_LF_WINDOW_TARGET_POSITION_SET"},
            {BODY, "BODYWORK_RF_WINDOW_TARGET_POSITION_SET"},
            {BODY, "BODYWORK_LR_WINDOW_TARGET_POSITION_SET"},
            {BODY, "BODYWORK_RR_WINDOW_TARGET_POSITION_SET"},
            {SETTING, "SET_BACK_DOOR_OPEN_HEIGHT"},
            {SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_COLOR_SET"},
            {SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_BRIGHTNESS_SET"},
            {SETTING, "SET_INTERIOR_ATMOSPHERE_LAMP_AREA_SET"},
            {ENERGY, "ENERGY_OPERATION_MODE_SET"},
            {ENERGY, "ENERGY_ROAD_SURFACE_MODE"},
            {CHARGING, "CHARGING_SOC_SAVE_SWITCH_SET"},
            {CHARGING, "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET"},
            {LIGHT, "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE_SET"},
            {ENGINE, "ENGINE_VOICE_SIMULATOR_STATE_SET"},
            {LIGHT, "LIGHT_MUSIC_RHYTHM_MODE_SET"},
            {SETTING, "SET_CAR_BACK_DOOR_ELECTRIC_MODE_SET"},
            {INSTRUMENT, "INSTRUMENT_BACKLIGHT_BRIGHTNESS_SET"},
            {ADAS, "ADAS_CMD_HDC_SWITCH_SET"},
    };

    /** 需要授予的 BYD 运行时权限（少一个，对应车控就是 0x80000008） */
    private static final String[] NEED_PERMS = {
            "BYDAUTO_AC_COMMON", "BYDAUTO_AC_GET", "BYDAUTO_AC_SET",
            "BYDAUTO_SETTING_COMMON", "BYDAUTO_SETTING_GET", "BYDAUTO_SETTING_SET",
            "BYDAUTO_BODYWORK_COMMON", "BYDAUTO_BODYWORK_GET", "BYDAUTO_BODYWORK_SET",
            "BYDAUTO_ENERGY_COMMON", "BYDAUTO_ENERGY_GET", "BYDAUTO_ENERGY_SET",
            "BYDAUTO_CHARGING_COMMON", "BYDAUTO_CHARGING_GET", "BYDAUTO_CHARGING_SET",
            "BYDAUTO_INSTRUMENT_COMMON", "BYDAUTO_INSTRUMENT_GET", "BYDAUTO_INSTRUMENT_SET",
            "BYDAUTO_ADAS_GET", "BYDAUTO_ADAS_SET",
            "BYDAUTO_LIGHT_COMMON", "BYDAUTO_LIGHT_GET", "BYDAUTO_LIGHT_SET",
            "BYDAUTO_ENGINE_COMMON", "BYDAUTO_ENGINE_GET", "BYDAUTO_ENGINE_SET",
            "BYDAUTO_DOOR_LOCK_COMMON",
    };

    /**
     * 只读自检：把上面三张表逐条对照当前车机，缺失项在最前面汇总。
     * 全程只调 get 类接口，不会动车控（可以放心在行驶中按）。
     */
    static String selfCheck() {
        StringBuilder sb = new StringBuilder();
        List<String> bad = new ArrayList<String>();
        for (Object[] row : CONTRACT) {
            String cls = (String) row[0];
            String name = (String) row[1];
            int argc = ((Integer) row[2]).intValue();
            String label = (String) row[3];
            if (!exists(cls)) {
                bad.add("设备缺失 " + simple(cls) + "（" + label + "）");
                continue;
            }
            Object dev = device(cls);
            if (dev == null) {
                bad.add("实例化失败 " + simple(cls) + "（" + label + "）");
                continue;
            }
            if (find(dev.getClass(), name, argc) == null) {
                bad.add("方法缺失 " + simple(cls) + "." + name + "/" + argc + "（" + label + "）");
            }
        }
        for (Object[] row : WRITE_FEATURE_DEVICES) {
            String devCls = (String) row[0];
            String f = (String) row[1];
            int id = featId(f, Integer.MIN_VALUE);
            if (id == Integer.MIN_VALUE) {
                bad.add("feature 常量缺失 " + f);
                continue;
            }
            Boolean allowed = whitelisted(devCls, id);
            if (allowed != null && !allowed.booleanValue()) {
                bad.add("feature 不在 " + simple(devCls) + " 白名单（会被 0x80000008 拒）: " + f);
            }
        }
        if (ctx != null) {
            for (String p : NEED_PERMS) {
                try {
                    if (ctx.checkSelfPermission("android.permission." + p)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        bad.add("权限未授予 " + p);
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        sb.append("车控自检（只读）\n");
        sb.append(bad.isEmpty() ? "■ 通道齐全 ✅\n"
                : ("■ 有 " + bad.size() + " 项问题 ❌\n"));
        for (String b : bad) {
            sb.append("  · ").append(b).append('\n');
        }

        sb.append("\n当前值：\n");
        sb.append("  空调运行 ").append(acOn() ? "开" : "关").append('\n');
        int t = acTempRead();
        sb.append("  主驾温度 ").append(t == AC_READ_FAIL ? "读不到" : (t + "℃")).append('\n');
        sb.append("  保电状态 ").append(socSaveLabel()).append('\n');
        sb.append("  陡坡缓降 ").append(hdcLabel()).append('\n');
        sb.append("  门锁 ").append(getLabel(SETTING, "getDoorLock", 0)).append('\n');
        sb.append("  转向助力 ").append(getLabel(SETTING, "getSteerAssis", 0)).append('\n');
        sb.append("  能量回馈 ").append(getLabel(SETTING, "getEnergyFeedback", 0)).append('\n');
        sb.append("  主驾加热 ").append(getLabel(SETTING, "getSeatHeatingState", 1, 1)).append('\n');
        sb.append("  主驾通风 ").append(getLabel(SETTING, "getSeatVentilatingState", 1, 1)).append('\n');
        sb.append("  氛围灯亮度 ").append(getLabel(SETTING, "getIALBrightness", 0)).append('\n');
        sb.append("  氛围灯颜色 ").append(getLabel(SETTING, "getIALColor", 0)).append('\n');
        sb.append("  仪表亮度 ").append(getLabel(INSTRUMENT, "getBacklightBrightness", 0)).append('\n');
        sb.append("  天窗开度 ").append(getLabel(BODY, "getWindowOpenPercent", 1, 5)).append('\n');
        sb.append("  遮阳帘开度 ").append(getLabel(BODY, "getWindowOpenPercent", 1, 6)).append('\n');
        sb.append("  尾门电动模式 ").append(getLabel(SETTING, "getBackDoorElectricMode", 0)).append('\n');
        return sb.toString();
    }

    private static String socSaveLabel() {
        int st = socSaveState();
        return st == 2 ? "强制保电" : (st == 1 ? "智能保电" : (st == 0 ? "读不到" : ("未知 " + st)));
    }

    /**
     * feature id 是否在该设备的白名单里（BYDAutoDeviceFeaturesMap.getFeatureIdsFromDevice）。
     * AbsBYDAutoDevice.set 就是拿这个集合做闸门：不在里面直接返回 0x80000008，不下发。
     *
     * @return null 表示查不到（老固件没有这个 API），true/false 才是结论
     */
    private static Boolean whitelisted(String devCls, int featureId) {
        Object dev = device(devCls);
        if (dev == null) {
            return null;
        }
        try {
            Object typeObj = dev.getClass().getMethod("getDevicetype").invoke(dev);
            int type = toInt(typeObj);
            Class<?> map = Class.forName("android.hardware.bydauto.BYDAutoDeviceFeaturesMap");
            Method m = map.getMethod("getFeatureIdsFromDevice", int.class);
            Object set = m.invoke(null, Integer.valueOf(type));
            if (!(set instanceof java.util.Set)) {
                return null;
            }
            return Boolean.valueOf(((java.util.Set<?>) set).contains(Integer.valueOf(featureId)));
        } catch (Throwable t) {
            return null;
        }
    }

    private static String hdcLabel() {
        int st = hdcState();
        return st == 1 ? "开" : (st == 0 ? "关" : (st == 2 ? "无效" : "读不到"));
    }

    /** 读一个 getter 并转成字符串；args 用于带参数的 getter（通道验证页也用它显示回读值） */
    static String getLabel(String devCls, String method, int argc, int... args) {
        Object dev = device(devCls);
        if (dev == null) {
            return "设备缺失";
        }
        Method m = find(dev.getClass(), method, argc);
        if (m == null) {
            return "方法缺失";
        }
        try {
            Object[] a = new Object[argc];
            for (int i = 0; i < argc; i++) {
                a[i] = Integer.valueOf(i < args.length ? args[i] : 0);
            }
            return String.valueOf(m.invoke(dev, a));
        } catch (Throwable t) {
            return "读取失败";
        }
    }

    /** 车型能力探测：类是否存在 + 全部方法签名 + 关键常量值，用于回传适配 */
    static String probe() {
        StringBuilder sb = new StringBuilder();
        // 先给结论：我们依赖的通道/常量/权限有没有缺；再看全量方法清单
        sb.append(selfCheck()).append('\n');
        sb.append("BYD SDK 全量探测\n");
        String[] all = {AC, BODY, LIGHT, DOOR, SETTING, MEDIA, GEARBOX, ENERGY,
                PANO, ADAS, POWER, STAT, CHARGER, SPECIAL};
        for (String cls : all) {
            String s = simple(cls);
            if (!exists(cls)) {
                sb.append("\n■ ").append(s).append("  不存在\n");
                continue;
            }
            Object dev = device(cls);
            sb.append("\n■ ").append(s);
            sb.append(dev == null ? "  取实例失败\n" : "  OK\n");
            List<String> sets = new ArrayList<String>();
            List<String> gets = new ArrayList<String>();
            try {
                Class<?> c = Class.forName(cls);
                for (Method m : c.getMethods()) {
                    if (m.getDeclaringClass() == Object.class) {
                        continue;
                    }
                    StringBuilder sig = new StringBuilder(m.getName()).append('(');
                    Class<?>[] pt = m.getParameterTypes();
                    for (int i = 0; i < pt.length; i++) {
                        if (i > 0) {
                            sig.append(',');
                        }
                        sig.append(pt[i].getSimpleName());
                    }
                    sig.append(')');
                    if (m.getName().startsWith("set") || m.getName().startsWith("start")
                            || m.getName().startsWith("stop") || m.getName().startsWith("control")) {
                        sets.add(sig.toString());
                    } else {
                        gets.add(sig.toString());
                    }
                }
                Field[] fs = c.getFields();
                List<String> cis = new ArrayList<String>();
                for (Field f : fs) {
                    if ((f.getModifiers() & java.lang.reflect.Modifier.STATIC) == 0
                            || f.getType() != int.class) {
                        continue;
                    }
                    try {
                        cis.add(f.getName() + "=" + f.getInt(null));
                    } catch (Throwable ignored) {
                    }
                }
                if (!sets.isEmpty()) {
                    sb.append("  set: ").append(join(sets)).append('\n');
                }
                if (!cis.isEmpty()) {
                    sb.append("  常量: ").append(join(cis)).append('\n');
                }
                if (gets.size() > 0 && gets.size() < 40) {
                    sb.append("  get: ").append(join(gets)).append('\n');
                }
            } catch (Throwable t) {
                sb.append("  探测失败: ").append(t).append('\n');
            }
        }

        // 私有 feature 常量：真车适配时用来确认车窗/尾门/氛围灯/模式的 id 是否可写
        try {
            Class<?> fc = Class.forName(FEATURE_IDS);
            List<String> hit = new ArrayList<String>();
            for (Field f : fc.getFields()) {
                if (f.getType() != int.class) {
                    continue;
                }
                String n = f.getName();
                if (n.contains("WINDOW") || n.contains("SEAT") || n.contains("IAL")
                        || n.contains("ATMOSPHERE") || n.contains("ROAD") || n.contains("OPERATION")
                        || n.contains("SUNROOF") || n.contains("DOOR") || n.contains("HEAT")
                        || n.contains("VENT") || n.contains("TRUNK") || n.contains("TAIL")) {
                    try {
                        hit.add(n + "=" + f.getInt(null));
                    } catch (Throwable ignored) {
                    }
                }
            }
            sb.append("\n■ FeatureIds 命中 ").append(hit.size()).append("\n  ")
                    .append(join(hit)).append('\n');
        } catch (Throwable t) {
            sb.append("\n■ FeatureIds 不可读: ").append(cause(t)).append('\n');
        }
        return sb.toString();
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s);
        }
        return sb.toString();
    }
}
