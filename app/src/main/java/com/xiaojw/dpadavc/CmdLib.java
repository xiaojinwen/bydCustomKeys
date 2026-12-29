package com.xiaojw.dpadavc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 指令目录：既是指令选择器的数据源，也用于区分「不支持」与「拼错」。
 *
 * 每条指令带参数规格（kind），界面据此弹出枚举选择 / 数值滑杆 / 文本输入，
 * 用户不需要手敲语法。prefix 是拼接时保留的固定部分。
 */
public final class CmdLib {

    public static final int K_NONE = 0;
    public static final int K_ENUM = 1;
    public static final int K_NUM = 2;
    public static final int K_TEXT = 3;
    /** 二级选择：先选车控开关名，再选开/关 */
    public static final int K_SWITCH = 4;
    /** 触摸取点：进专门的页面点屏幕选坐标，也可以分开填 X / Y */
    public static final int K_TAP = 5;

    public static final class Item {
        public final String group;
        public final String cmd;
        public final String prefix;
        public final String desc;
        public final boolean ok;
        public final int kind;
        public final String[] opts;
        public final int min;
        public final int max;
        public final int step;
        public final int def;
        public final String unit;

        Item(String group, String cmd, String prefix, String desc, boolean ok, int kind,
             String[] opts, int min, int max, int step, int def, String unit) {
            this.group = group;
            this.cmd = cmd;
            this.prefix = prefix;
            this.desc = desc;
            this.ok = ok;
            this.kind = kind;
            this.opts = opts;
            this.min = min;
            this.max = max;
            this.step = step;
            this.def = def;
            this.unit = unit;
        }
    }

    private static final List<Item> LIST = new ArrayList<Item>();

    private static Item no(String g, String c, String d, boolean ok) {
        LIST.add(new Item(g, c, c, d, ok, K_NONE, null, 0, 0, 0, 0, ""));
        return LIST.get(LIST.size() - 1);
    }

    private static void en(String g, String prefix, String d, boolean ok, String... opts) {
        LIST.add(new Item(g, prefix + opts[0], prefix, d, ok, K_ENUM, opts, 0, 0, 0, 0, ""));
    }

    private static void num(String g, String prefix, String d, boolean ok,
                            int min, int max, int step, int def, String unit) {
        LIST.add(new Item(g, prefix + def, prefix, d, ok, K_NUM, null, min, max, step, def, unit));
    }

    /** 参数是「包名 / 应用名」的指令：界面改成从已装应用里选，不用手打包名 */
    public static boolean isAppArg(String prefix) {
        if (prefix == null) {
            return false;
        }
        return "启动应用:".equals(prefix) || "强制关闭:".equals(prefix) || "画中画:".equals(prefix)
                || "投屏:".equals(prefix) || "禁用:".equals(prefix) || "启用:".equals(prefix);
    }

    private static void txt(String g, String prefix, String d, String sample, boolean ok) {
        LIST.add(new Item(g, prefix + sample, prefix, d, ok, K_TEXT, null, 0, 0, 0, 0, ""));
    }

    static {
        final String V = "360 影像";
        no(V, "360前视角", "前视 2D", true);
        no(V, "360后视角", "后视 2D", true);
        no(V, "360左视角", "左视 2D", true);
        no(V, "360右视角", "右视 2D", true);
        no(V, "360前广角", "前广角 / 左右鱼眼", true);
        no(V, "360后广角", "后广角 / 四角度鱼眼", true);
        no(V, "3D切换", "2D ⇄ 3D 来回切（AVC 原生开关码 3016）", true);
        no(V, "安全环顾", "先切进 3D，绕车一圈，再回 2D 前视", true);
        no(V, "启动360", "调出全景影像", true);
        no(V, "关摄像头", "退出全景界面", true);
        num(V, "摄像头", "0 前 / 1 后 / 2 左 / 3 右", true, 0, 3, 1, 0, "");
        no(V, "360前视循环", "前视 2D ⇄ 前广角 来回切", true);
        no(V, "360后视循环", "后视 2D ⇄ 后广角 来回切", true);

        final String C = "车控·设置";
        num(C, "SOC:", "保电目标点（混动）", true, 15, 70, 1, 25, "%");
        no(C, "智能保电", "SOC 交给系统按需维持（关闭强制保电开关，混动）", true);
        no(C, "强制保电", "按上面的 SOC 目标点强制保电（打开保电开关，混动）", true);
        no(C, "切换保电", "强制 ⇄ 智能 保电来回切（读当前状态再翻，混动）", true);
        no(C, "EV模式", "切到纯电驱动（混动车型，SDK ENERGY_MODE_EV）", true);
        no(C, "强制EV", "强制纯电（电量低/低温时车机可能不接受）", true);
        no(C, "HEV模式", "切到混动驱动（SDK ENERGY_MODE_HEV）", true);
        en(C, "能量回馈:", "松电门后的回收强度", true, "标准", "较大");
        en(C, "转向助力:", "方向盘手感", true, "舒适", "运动");
        en(C, "车控:开锁方式=", "解锁范围", true, "四门", "仅驾驶员");
        num(C, "车控:回家照明=", "0 表示关闭", true, 0, 60, 10, 10, "秒");
        num(C, "车控:离家照明=", "0 表示关闭", true, 0, 60, 10, 10, "秒");
        LIST.add(new Item(C, "车控:锁车升窗=开", "车控:", "锁车自动关窗等 18 个开关",
                true, K_SWITCH, null, 0, 0, 0, 0, ""));

        final String P = "车控·动作";
        no(P, "打开天窗", "天窗开到最大", true);
        no(P, "关闭天窗", "关闭天窗", true);
        no(P, "天窗透气", "天窗起翘透气（不是平移开一条缝）", true);
        num(P, "天窗开度:", "0 关；21~100 为开度百分比", true, 0, 100, 1, 50, "%");
        no(P, "开遮阳帘", "遮阳帘收起（透光）", true);
        no(P, "关遮阳帘", "遮阳帘展开（遮阳）", true);
        num(P, "遮阳帘开度:", "0 全展开；100 全收起", true, 0, 100, 1, 50, "%");
        no(P, "开氛围灯", "氛围灯亮到 3 档（SDK 无独立开关，关＝亮度 0）", true);
        no(P, "关氛围灯", "氛围灯亮度压到 0（最暗）", true);
        en(P, "氛围灯色:", "颜色：1 冰蓝 / 2 冷白 / 3 暖白 / 4 橙红 / 5 正红 / 6 紫红 / 7 深蓝",
                true, "1", "2", "3", "4", "5", "6", "7");
        num(P, "氛围灯亮度:", "亮度 0~5（0 最暗 5 最亮）", true, 0, 5, 1, 3, "");
        en(P, "氛围灯区域:", "亮哪块区域", true, "前排", "后排", "全车");
        no(P, "锁车", "中控上锁", true);
        no(P, "解锁", "中控解锁", true);
        no(P, "陡坡缓降开", "打开陡坡缓降（ADAS 域 HDC）", true);
        no(P, "陡坡缓降关", "关闭陡坡缓降", true);
        no(P, "陡坡缓降", "按当前状态切换陡坡缓降", true);
        no(P, "运动模式", "整车运行模式（实验）", true);
        no(P, "正常模式", "整车运行模式（实验）", true);
        no(P, "经济模式", "整车运行模式（实验）", true);

        final String W = "车控·车窗";
        en(W, "全部车窗:", "四扇一起动，档位由车机执行", true, "全开", "关", "半开", "透气");
        en(W, "主驾车窗:", "只动主驾这一扇", true, "全开", "关", "半开", "透气");
        en(W, "副驾车窗:", "只动副驾这一扇", true, "全开", "关", "半开", "透气");
        en(W, "左后车窗:", "只动左后这一扇", true, "全开", "关", "半开", "透气");
        en(W, "右后车窗:", "只动右后这一扇", true, "全开", "关", "半开", "透气");

        // 舒适域：对标迪粉桌面的车控指令，写通道都走 SDK 的 FeatureIds「_SET」项
        final String CF = "车控·舒适";
        no(CF, "开无线充", "打开手机无线充电板", true);
        no(CF, "关无线充", "关闭手机无线充电板", true);
        no(CF, "日行灯开", "白天也点亮日行灯（静默，不弹提示）", true);
        no(CF, "日行灯关", "关闭日行灯（静默）", true);
        no(CF, "引擎模拟开", "低速行人提示音开", true);
        no(CF, "引擎模拟关", "低速行人提示音关", true);
        num(CF, "主驾通风:", "坐垫/靠背通风档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "副驾通风:", "副驾通风档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "左后通风:", "左后通风档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "右后通风:", "右后通风档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "主驾加热:", "坐垫/靠背加热档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "副驾加热:", "副驾加热档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "左后加热:", "左后加热档位，0 = 关", true, 0, 3, 1, 1, "档");
        num(CF, "右后加热:", "右后加热档位，0 = 关", true, 0, 3, 1, 1, "档");
        no(CF, "主驾按摩开", "主驾座椅按摩（波浪模式）", true);
        no(CF, "主驾按摩关", "关闭主驾按摩", true);
        no(CF, "副驾按摩开", "副驾座椅按摩（波浪模式）", true);
        no(CF, "副驾按摩关", "关闭副驾按摩", true);
        no(CF, "氛围灯律动开", "氛围灯跟随音乐律动", true);
        no(CF, "氛围灯律动关", "关闭氛围灯音乐律动", true);
        no(CF, "开后备箱", "电动尾门打开", true);
        no(CF, "关后备箱", "电动尾门关闭", true);
        no(CF, "停后备箱", "电动尾门暂停（再按继续/反向）", true);
        num(CF, "后备箱高度:", "尾门开启高度 15~100", true, 15, 100, 5, 80, "%");
        num(CF, "主驾车窗位置:", "车窗目标开度 0~100%（走 TARGET_POSITION 写口，CanFD 平台才有效）",
                true, 0, 100, 5, 50, "%");
        num(CF, "副驾车窗位置:", "车窗目标开度 0~100%", true, 0, 100, 5, 50, "%");
        num(CF, "左后车窗位置:", "车窗目标开度 0~100%", true, 0, 100, 5, 50, "%");
        num(CF, "右后车窗位置:", "车窗目标开度 0~100%", true, 0, 100, 5, 50, "%");
        num(CF, "仪表亮度:", "仪表背光 1~22（会先关掉自动/联动模式，否则夜里被压暗）", true, 1, 22, 1, 10, "");
        no(CF, "里程1清零", "小计里程 1 清零（不可撤销）", true);
        no(CF, "里程2清零", "小计里程 2 清零（不可撤销）", true);

        final String F = "车控·高级";
        txt(F, "车控:", "任意车控功能常量=值，常量名见「设置 → 车控功能清单」",
                "SET_IAL_ALL_BRIGHTNESS=5", true);

        final String U = "界面";
        no(U, "返回", "系统返回", true);
        no(U, "回到主页", "回桌面", true);
        no(U, "最近任务", "任务列表", true);
        no(U, "通知栏", "下拉通知", true);
        no(U, "快捷设置", "快捷开关面板", true);
        no(U, "分屏", "分屏", true);
        no(U, "全屏显示", "隐藏状态栏与导航栏", true);
        no(U, "退出全屏", "恢复状态栏与导航栏", true);
        no(U, "导航栏开关", "显示/隐藏底部导航栏", true);
        no(U, "空调面板", "打开空调界面", true);
        no(U, "智能助理", "唤起语音助手", true);
        no(U, "无障碍设置", "打开无障碍设置页", true);
        no(U, "ADB设置", "打开开发者选项", true);
        no(U, "开ADB", "打开无线 ADB 5555", true);
        no(U, "关ADB", "关闭无线 ADB", true);

        final String A = "应用";
        txt(A, "启动应用:", "包名或应用名", "微信", true);
        txt(A, "强制关闭:", "强停应用", "微信", true);
        txt(A, "画中画:", "以自由小窗打开", "微信", true);
        txt(A, "投屏:", "投到副屏", "微信", true);
        txt(A, "禁用:", "停用应用", "包名", true);
        txt(A, "启用:", "恢复应用", "包名", true);

        final String M = "媒体";
        no(M, "上一曲", "媒体上一曲", true);
        no(M, "下一曲", "媒体下一曲", true);
        no(M, "播放", "播放", true);
        no(M, "暂停", "暂停", true);
        num(M, "音量:", "系统音量百分比", true, 0, 100, 5, 40, "%");
        no(M, "静音", "媒体静音/恢复（只静音乐，不影响小迪语音）", true);
        no(M, "解除静音", "静音后忘了恢复时用：强制放开媒体音量", true);

        final String S = "系统";
        no(S, "截图", "保存到 /sdcard/Pictures", true);
        no(S, "灭屏", "关闭屏幕，按键可唤醒", true);
        num(S, "屏幕亮度:", "背光百分比", true, 0, 100, 5, 50, "%");
        no(S, "开WIFI", "打开无线网络", true);
        no(S, "关WIFI", "关闭无线网络", true);
        no(S, "清理加速", "结束后台进程", true);
        txt(S, "提示:", "弹出 Toast", "已执行", true);
        txt(S, "语音:", "小迪 TTS 播报", "到家了", true);

        final String AC = "空调";
        no(AC, "空调模式切换", "进入/退出空调模式：期间方向键全局调温度风量、中间键 = 空调开关，10 秒无操作自动退出", true);
        no(AC, "空调开", "开启空调", true);
        no(AC, "空调关", "关闭空调", true);
        no(AC, "空调开关", "按当前状态切换", true);
        no(AC, "后空调开", "后排空调开", true);
        no(AC, "后空调关", "后排空调关", true);
        num(AC, "温度:", "主驾温度", true, 17, 33, 1, 24, "℃");
        num(AC, "风量:", "风量档位", true, 1, 7, 1, 3, "档");
        no(AC, "内外循环", "按当前状态切换", true);
        no(AC, "内循环", "内循环", true);
        no(AC, "外循环", "外循环", true);
        no(AC, "自动空调", "切到 AUTO", true);
        no(AC, "分控开", "双温区独立", true);
        no(AC, "分控关", "取消双温区", true);
        no(AC, "前除霜", "按当前状态切换", true);
        no(AC, "前除霜开", "前风挡除霜开", true);
        no(AC, "前除霜关", "前风挡除霜关", true);
        no(AC, "后除霜", "按当前状态切换", true);
        no(AC, "后除霜开", "后风挡/后视镜除霜开", true);
        no(AC, "后除霜关", "后风挡/后视镜除霜关", true);
        no(AC, "通风", "驻车通风", true);
        no(AC, "静默吹脸", "出风模式", true);
        no(AC, "静默吹脚", "出风模式", true);
        no(AC, "静默吹玻璃", "出风模式", true);
        no(AC, "静默吹脸吹脚", "出风模式", true);
        no(AC, "静默吹脸吹玻璃", "出风模式", true);

        final String G = "语法";
        no(G, "空白指令", "什么都不做，用于占位", true);
        txt(G, "变量:", "给智能场景用的变量", "模式=1", true);
        txt(G, "SHELL:", "root 执行命令", "input keyevent 3", true);
        LIST.add(new Item(G, "点击:500x300", "点击:", "点屏幕选位置；X / Y 也能分开填",
                true, K_TAP, null, 0, 0, 0, 0, ""));

        // 原「不可用」组里的仪表亮度、座椅加热/通风、后备箱都已接通车控通道，
        // 并入「车控·舒适」；剩下的条目没有可靠写通道，不再用假条目占位。
    }

    private static List<Item> CACHE;
    private static Set<String> KNOWN;
    private static List<String> GROUPS;

    public static synchronized List<Item> items() {
        return LIST;
    }

    public static synchronized List<String> groups() {
        if (GROUPS == null) {
            LinkedHashSet<String> set = new LinkedHashSet<String>();
            for (Item it : LIST) {
                set.add(it.group);
            }
            GROUPS = new ArrayList<String>(set);
        }
        return GROUPS;
    }

    public static synchronized List<Item> byGroup(String group) {
        List<Item> out = new ArrayList<Item>();
        for (Item it : LIST) {
            if (it.group.equals(group)) {
                out.add(it);
            }
        }
        return out;
    }

    /** 是否是已知指令名（用于把「不支持」和「拼错」区分开） */
    public static synchronized boolean known(String cmd) {
        if (KNOWN == null) {
            Set<String> s = new HashSet<String>();
            for (Item it : items()) {
                String c = it.cmd;
                int i = c.indexOf(':');
                if (i > 0) {
                    c = c.substring(0, i);
                }
                s.add(c);
            }
            s.addAll(Arrays.asList("蓝牙", "车载蓝牙", "双闪", "雨刮", "后视镜折叠",
                    "座椅按摩", "打开天窗", "关闭天窗", "仅关天窗",
                    "开室内灯", "关室内灯", "开无线充", "关无线充",
                    "引擎模拟开", "引擎模拟关", "打开缓降", "关闭缓降", "开后备箱", "关后备箱",
                    "最大回馈", "标准回馈", "强制保电", "智能保电",
                    "左前开", "左前关", "右前开", "右前关", "左后开", "左后关",
                    "右后开", "右后关", "主驾通风", "副驾通风", "主驾加热", "副驾加热",
                    "左前按摩开", "左前按摩关", "右前按摩开", "右前按摩关",
                    "关闭座椅", "里程1清零", "里程2清零"));
            // 迪粉桌面专属生态（LED 屏、车外语音/音效、MQTT、车模、壁纸、聊天室、报表、
            // 悬浮/画中画系列）依赖它的 di_sp 提权服务与资源包，本模块不实现，
            // 因此不再放进「已知指令」——命中不到就当未知指令，别让用户空等。
            KNOWN = s;
        }
        return KNOWN.contains(cmd);
    }
}
