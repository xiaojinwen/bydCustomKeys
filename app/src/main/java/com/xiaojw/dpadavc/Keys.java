package com.xiaojw.dpadavc;

import java.util.ArrayList;
import java.util.List;

/** 键值 / 视角码 / 全局动作 的内置词表（键值取自车机 keylayout 与 BYD 开放平台说明书） */
public final class Keys {

    /** 硬件「长按」上报的独立键值 -> 基础键值 */
    private static final int[][] LP_PAIRS = {
            {269, 268}, {271, 270}, {312, 290}, {301, 300},
            {90, 89}, {116, 115}, {117, 114}, {306, 305}, {352, 351},
    };

    public static int baseOfLp(int code) {
        for (int[] p : LP_PAIRS) {
            if (p[0] == code) {
                return p[1];
            }
        }
        return -1;
    }

    /**
     * 「方向盘中间键」的候选键值：113 = AUTO_VOLUME_MUTE、164 = 系统静音键、
     * 293 = APP_SWITCH（唐/宋等车型的方向盘中间键就是任务切换码）。
     * 只要用户没把中间键学习成别的键，这几个码一律视为中间键。
     */
    private static final int[] MID_CODES = {113, 164, 293};

    public static boolean isMidCode(int code) {
        for (int c : MID_CODES) {
            if (c == code) {
                return true;
            }
        }
        return false;
    }

    private static final int[] PRESET = {
            87, 88, 291, 292, 293,
            288, 289, 290,
            266, 267, 268, 270, 269, 271,
            307, 308, 115, 114, 113,
            89, 92, 300, 305, 306, 351, 352,
            302, 303, 304,
    };

    public static List<Integer> presets() {
        List<Integer> list = new ArrayList<Integer>();
        for (int c : PRESET) {
            list.add(Integer.valueOf(c));
        }
        return list;
    }

    public static String nameOf(int code) {
        switch (code) {
            // 左右方向键沿用标准媒体键码：87 = MEDIA_NEXT（右）、88 = MEDIA_PREVIOUS（左）
            case 87:  return "下一曲（右方向）";
            case 88:  return "上一曲（左方向）";
            case 291: return "上方向键";
            case 292: return "下方向键";
            case 293: return "任务切换键";
            case 288: return "全景影像键";
            case 289: return "影像视角切换键";
            case 290: return "语音键";
            case 312: return "语音键（长按）";
            case 266: return "电话接听键";
            case 267: return "电话挂断键";
            case 268: return "媒体上一曲";
            case 269: return "媒体上一曲（长按）";
            case 270: return "媒体下一曲";
            case 271: return "媒体下一曲（长按）";
            case 307: return "播放键";
            case 308: return "暂停键";
            case 115: return "音量 +";
            case 114: return "音量 −";
            case 113: return "静音键";
            case 89:  return "模式键";
            case 90:  return "模式键（长按）";
            case 91:  return "保存日志键";
            case 92:  return "屏保键";
            case 300: return "自定义键";
            case 301: return "自定义键（长按）";
            case 305: return "自定义键·短按";
            case 306: return "自定义键·长按";
            case 351: return "右侧自定义键·短按";
            case 352: return "右侧自定义键·长按";
            case 302: return "影像平移·后";
            case 303: return "影像平移·前";
            case 304: return "影像平移·左";
            case 311: return "全景算法异常信号";
            case 313: return "后排屏暂停";
            case 314: return "后排屏上一个";
            case 315: return "后排屏下一个";
            case 316: return "后排屏播放";
            case 4:   return "返回（系统）";
            case 3:   return "主页（系统）";
            case 24:  return "音量 +（系统）";
            case 25:  return "音量 −（系统）";
            case 26:  return "电源键";
            case 19:  return "方向上（系统）";
            case 20:  return "方向下（系统）";
            case 21:  return "方向左（系统）";
            case 22:  return "方向右（系统）";
            case 23:  return "确定键";
            case 85:  return "播放/暂停";
            case 86:  return "停止";
            case 126: return "播放";
            case 127: return "暂停";
            case 130: return "媒体键";
            default:  return "键值 " + code;
        }
    }

    // ---------------- 360 视角码 ----------------

    public static final class View2 {
        public final int code;
        public final String label;

        View2(int code, String label) {
            this.code = code;
            this.label = label;
        }
    }

    private static final View2[] VIEWS = {
            new View2(3001, "前视 2D"),
            new View2(3002, "后视 2D"),
            new View2(3003, "左视 2D"),
            new View2(3004, "右视 2D"),
            new View2(3006, "前广角"),
            new View2(3007, "后广角"),
            new View2(3008, "右侧边缘"),
            // 3005 不是「左前 3D」：AVC 里是 KEYCODE_UI_180，前后视角对翻
            new View2(3005, "前后对翻 180°"),
            // 3012~3015 只在「当前已经在 3D 体系」时有效，2D 状态下发过去会被丢弃
            new View2(3012, "3D 前（需在 3D 模式）"),
            new View2(3013, "3D 后（需在 3D 模式）"),
            new View2(3014, "3D 左后（需在 3D 模式）"),
            new View2(3015, "3D 右后（需在 3D 模式）"),
            // 双向开关：按一次翻一次，不依赖当前在哪边
            new View2(3016, "2D ⇄ 3D 切换（开关）"),
    };

    public static List<View2> views() {
        List<View2> list = new ArrayList<View2>();
        for (View2 v : VIEWS) {
            list.add(v);
        }
        return list;
    }

    public static final int[] GROUP_FRONT = {3001, 3006};
    public static final int[] GROUP_REAR = {3002, 3007};

    // ---------------- 全局动作 ----------------

    public static final String[][] GLOBAL = {
            {"back", "返回"},
            {"home", "回到主页"},
            {"recents", "最近任务"},
            {"notif", "下拉通知栏"},
            {"qs", "快捷设置面板"},
            {"split", "分屏"},
    };

    public static String globalLabel(String key) {
        for (String[] g : GLOBAL) {
            if (g[0].equals(key)) {
                return g[1];
            }
        }
        return key;
    }
}
