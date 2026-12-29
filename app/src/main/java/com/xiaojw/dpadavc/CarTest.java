package com.xiaojw.dpadavc;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 通道验证：把每个能控的车控 / 系统通道做成「点一下就执行」的条目。
 *
 * <p>和 {@link BydCar#selfCheck()} 互补：那边验「通道在不在」（只读、零副作用），
 * 这边验「按下去到底有没有用」—— 执行完立刻回读，把「已下发 / 失败 / 回读值」摆出来。
 * 危险动作（锁车、后备箱、天窗、车窗、里程清零）在界面上要二次确认。
 */
public final class CarTest {

    /** 执行体：入参是界面上的取值（开关 0/1、档位、数值） */
    public interface Runner {
        boolean run(int v);
    }

    /** 回读体：返回给人看的一句话（读不到就返回空串） */
    public interface Reader {
        String read();
    }

    public static final class Item {
        public final String group;
        public final String label;
        /** 通道：设备.方法，仅展示/记日志 */
        public final String channel;
        /** act = 单按钮；sw = 开/关；range = 档位/数值 */
        public final String kind;
        public final int min;
        public final int max;
        public final int def;
        /** 需要二次确认（会动车外/门窗/里程） */
        public final boolean danger;
        final Runner runner;
        final Reader reader;

        Item(String group, String label, String channel, String kind,
             int min, int max, int def, boolean danger, Runner runner, Reader reader) {
            this.group = group;
            this.label = label;
            this.channel = channel;
            this.kind = kind;
            this.min = min;
            this.max = max;
            this.def = def;
            this.danger = danger;
            this.runner = runner;
            this.reader = reader;
        }

        /** 执行一次并记录结果 */
        public boolean exec(int v) {
            boolean ok;
            try {
                ok = runner.run(v);
            } catch (Throwable t) {
                DpadAvcService.logStatic("通道验证 " + label + " 异常: " + t);
                ok = false;
            }
            String val = readSafe();
            record(label, v, ok, val);
            DpadAvcService.logStatic("通道验证 " + label + "=" + v + " -> "
                    + (ok ? "已下发" : "失败") + (val.length() == 0 ? "" : "（回读 " + val + "）"));
            return ok;
        }

        public String readSafe() {
            if (reader == null) {
                return "";
            }
            try {
                String s = reader.read();
                return s == null ? "" : s;
            } catch (Throwable t) {
                return "?";
            }
        }
    }

    // ---------------- 结果记录 ----------------

    private static final Map<String, String> LAST = new LinkedHashMap<String, String>();
    private static int okCount;
    private static int badCount;

    private static void record(String label, int v, boolean ok, String val) {
        if (ok) {
            okCount++;
        } else {
            badCount++;
        }
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        LAST.put(label, (ok ? "✅ 已下发" : "❌ 失败")
                + "  " + ts
                + (val.length() == 0 ? "" : "  ｜ 回读 " + val));
    }

    /** 某个条目最近一次结果（空串表示还没试过） */
    public static String lastOf(String label) {
        String s = LAST.get(label);
        return s == null ? "" : s;
    }

    public static int okCount() {
        return okCount;
    }

    public static int badCount() {
        return badCount;
    }

    public static void clear() {
        LAST.clear();
        okCount = 0;
        badCount = 0;
    }

    // ---------------- 条目表 ----------------

    private static List<Item> items;

    public static List<Item> items() {
        if (items == null) {
            items = build();
        }
        return items;
    }

    private static Item act(String g, String label, String ch, Runner r, Reader rd) {
        return new Item(g, label, ch, "act", 0, 0, 0, false, r, rd);
    }

    private static Item actDanger(String g, String label, String ch, Runner r, Reader rd) {
        return new Item(g, label, ch, "act", 0, 0, 0, true, r, rd);
    }

    /** 开关：v=0 关 / 1 开 */
    private static Item sw(String g, String label, String ch, Runner r, Reader rd) {
        return new Item(g, label, ch, "sw", 0, 1, 1, false, r, rd);
    }

    private static Item swDanger(String g, String label, String ch, Runner r, Reader rd) {
        return new Item(g, label, ch, "sw", 0, 1, 1, true, r, rd);
    }

    private static Item range(String g, String label, String ch, int min, int max, int def,
                              Runner r, Reader rd) {
        return new Item(g, label, ch, "range", min, max, def, false, r, rd);
    }

    private static List<Item> build() {
        List<Item> l = new ArrayList<Item>();

        // ---- 空调 ----
        l.add(sw("空调", "空调", "Ac.start/stop", new Runner() {
            public boolean run(int v) { return BydCar.ac(v == 1); }
        }, new Reader() {
            public String read() { return BydCar.acOn() ? "开" : "关"; }
        }));
        l.add(range("空调", "主驾温度", "Ac.setAcTemperature", 17, 33, 24, new Runner() {
            public boolean run(int v) { return BydCar.acTemp("main", v); }
        }, null));
        l.add(range("空调", "风量", "Ac.setAcWindLevel", 1, 7, 3, new Runner() {
            public boolean run(int v) { return BydCar.acWind(v); }
        }, null));
        l.add(sw("空调", "外循环", "Ac.setAcCycleMode", new Runner() {
            public boolean run(int v) { return BydCar.acCycle(v == 1); }
        }, null));
        l.add(sw("空调", "前除霜", "Ac.setAcDefrostState", new Runner() {
            public boolean run(int v) { return BydCar.acDefrost(true, v == 1); }
        }, null));
        l.add(sw("空调", "后除霜", "Ac.setAcDefrostState", new Runner() {
            public boolean run(int v) { return BydCar.acDefrost(false, v == 1); }
        }, null));
        l.add(sw("空调", "后空调", "Ac.startRearAc/stopRearAc", new Runner() {
            public boolean run(int v) { return BydCar.acRear(v == 1); }
        }, null));
        l.add(sw("空调", "换气", "Ac.setAcVentilationState", new Runner() {
            public boolean run(int v) { return BydCar.acVent(v == 1); }
        }, null));

        // ---- 门窗 ----
        l.add(swDanger("门窗", "天窗", "Bodywork.voiceCtlMoonRoof", new Runner() {
            public boolean run(int v) { return BydCar.moonRoof(v == 1); }
        }, null));
        l.add(act("门窗", "天窗透气", "Bodywork.voiceCtlMoonRoof(5)", new Runner() {
            public boolean run(int v) { return BydCar.moonRoofVent(); }
        }, null));
        l.add(range("门窗", "天窗开度", "Bodywork.setMoonRoofState", 0, 100, 50, new Runner() {
            public boolean run(int v) { return BydCar.moonRoofPercent(v); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.BODY, "getWindowOpenPercent", 1, 5); }
        }));
        l.add(swDanger("门窗", "遮阳帘", "Bodywork.voiceCtlSunshadePanel", new Runner() {
            public boolean run(int v) { return BydCar.sunshade(v == 1); }
        }, null));
        l.add(range("门窗", "遮阳帘开度", "Bodywork.setSunshadeState", 0, 100, 50, new Runner() {
            public boolean run(int v) { return BydCar.sunshadePercent(v); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.BODY, "getWindowOpenPercent", 1, 6); }
        }));
        l.add(swDanger("门窗", "后备箱", "Setting.voiceCtlBackDoor", new Runner() {
            public boolean run(int v) { return BydCar.backDoor(v == 1); }
        }, null));
        l.add(act("门窗", "后备箱暂停", "Setting.voiceCtlBackDoor(2)", new Runner() {
            public boolean run(int v) { return BydCar.backDoorStop(); }
        }, null));
        l.add(actDanger("门窗", "四窗全开", "Bodywork.setAllWindowState(1)", new Runner() {
            public boolean run(int v) { return BydCar.windowAll(1); }
        }, null));
        l.add(actDanger("门窗", "四窗全关", "Bodywork.setAllWindowState(2)", new Runner() {
            public boolean run(int v) { return BydCar.windowAll(2); }
        }, null));
        l.add(swDanger("门窗", "主驾车窗（开/关）", "Bodywork.setBodyWindowCtrlState", new Runner() {
            public boolean run(int v) { return BydCar.windowCtrl(1, v == 1 ? 1 : 2); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.BODY, "getWindowOpenPercent", 1, 1); }
        }));
        // 车窗百分比（目标位置写口）：本车不在白名单里就不显示这一行
        windowPos(l, "主驾", 1);
        windowPos(l, "副驾", 2);
        windowPos(l, "左后", 3);
        windowPos(l, "右后", 4);

        // ---- 门锁 ----
        l.add(actDanger("门锁", "上锁", "Setting.setDoorLock(1)", new Runner() {
            public boolean run(int v) { return BydCar.doorLock(true); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getDoorLock", 0); }
        }));
        l.add(actDanger("门锁", "解锁", "Setting.setDoorLock(0)", new Runner() {
            public boolean run(int v) { return BydCar.doorLock(false); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getDoorLock", 0); }
        }));

        // ---- 座椅 ----
        seat(l, "主驾", 1);
        seat(l, "副驾", 2);
        seat(l, "左后", 3);
        seat(l, "右后", 4);

        // ---- 灯光 ----
        l.add(range("灯光", "氛围灯亮度", "Setting.setIALBrightness", 0, 5, 3, new Runner() {
            public boolean run(int v) { return BydCar.ialBrightness(v); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getIALBrightness", 0); }
        }));
        l.add(range("灯光", "氛围灯颜色", "Setting.setIALColor", 0, 31, 1, new Runner() {
            public boolean run(int v) { return BydCar.ialColor(v); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getIALColor", 0); }
        }));
        l.add(range("灯光", "氛围灯区域 1前/2后/3全", "Setting.setIALArea", 1, 3, 3, new Runner() {
            public boolean run(int v) { return BydCar.ialArea(v); }
        }, null));
        l.add(sw("灯光", "日行灯", "Light.setDayTimeLightState", new Runner() {
            public boolean run(int v) { return BydCar.dayRunningLight(v == 1); }
        }, null));
        l.add(sw("灯光", "氛围灯律动", "Light.LIGHT_MUSIC_RHYTHM_MODE_SET", new Runner() {
            public boolean run(int v) { return BydCar.lightRhythm(v == 1); }
        }, null));

        // ---- 仪表 ----
        l.add(range("仪表", "仪表亮度", "Instrument.setBacklightBrightness", 1, 22, 10,
                new Runner() {
                    public boolean run(int v) { return BydCar.instrumentBright(v); }
                }, new Reader() {
                    public String read() {
                        return BydCar.getLabel(BydCar.INSTRUMENT, "getBacklightBrightness", 0);
                    }
                }));
        l.add(actDanger("仪表", "里程 1 清零", "Instrument.resetMileage(1,1)", new Runner() {
            public boolean run(int v) { return BydCar.clearMileage(1); }
        }, null));
        l.add(actDanger("仪表", "里程 2 清零", "Instrument.resetMileage(2,1)", new Runner() {
            public boolean run(int v) { return BydCar.clearMileage(2); }
        }, null));

        // ---- 能量 ----
        l.add(sw("能量", "保电（0 智能 / 1 强制）", "Charging.setSocSaveSwitch", new Runner() {
            public boolean run(int v) { return BydCar.socSave(v == 1); }
        }, new Reader() {
            public String read() {
                int st = BydCar.socSaveState();
                return st == 2 ? "强制" : (st == 1 ? "智能" : "读不到");
            }
        }));
        l.add(range("能量", "SOC 目标", "Setting.setSOCTarget", 15, 70, 25, new Runner() {
            public boolean run(int v) { return BydCar.socTarget(v); }
        }, null));
        l.add(range("能量", "运行模式 1经济/2运动/3正常", "Energy.setOperationMode", 1, 3, 3,
                new Runner() {
                    public boolean run(int v) {
                        return BydCar.operationMode(v == 1 ? "ECONOMY" : (v == 2 ? "SPORT" : "NORMAL"));
                    }
                }, null));
        l.add(sw("能量", "能量回馈（0 较大 / 1 标准）", "Setting.setEnergyFeedback", new Runner() {
            public boolean run(int v) { return BydCar.energyFeedback(v == 1); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getEnergyFeedback", 0); }
        }));
        l.add(sw("能量", "转向助力（0 运动 / 1 舒适）", "Setting.setSteerAssis", new Runner() {
            public boolean run(int v) { return BydCar.steerAssis(v == 1); }
        }, new Reader() {
            public String read() { return BydCar.getLabel(BydCar.SETTING, "getSteerAssis", 0); }
        }));
        l.add(sw("能量", "手机无线充电", "Charging.CHARGE_WIRELESS_CHARGING_SWITCH_SET",
                new Runner() {
                    public boolean run(int v) { return BydCar.wirelessCharge(v == 1); }
                }, null));
        l.add(act("能量", "EV 纯电（混动车型）", "Energy.setEnergyMode(ENERGY_MODE_EV)", new Runner() {
            public boolean run(int v) {
                return BydCar.energyMode(BydCar.constInt(BydCar.ENERGY, 1, "ENERGY_MODE_EV"));
            }
        }, new Reader() {
            public String read() { return evLabel(); }
        }));
        l.add(act("能量", "强制 EV（混动车型）", "Energy.setEnergyMode(ENERGY_MODE_FORCE_EV)",
                new Runner() {
                    public boolean run(int v) {
                        return BydCar.energyMode(
                                BydCar.constInt(BydCar.ENERGY, 2, "ENERGY_MODE_FORCE_EV"));
                    }
                }, new Reader() {
                    public String read() { return evLabel(); }
                }));
        l.add(act("能量", "HEV 混动（混动车型）", "Energy.setEnergyMode(ENERGY_MODE_HEV)",
                new Runner() {
                    public boolean run(int v) {
                        return BydCar.energyMode(
                                BydCar.constInt(BydCar.ENERGY, 3, "ENERGY_MODE_HEV"));
                    }
                }, new Reader() {
                    public String read() { return evLabel(); }
                }));

        // ---- 驾驶辅助 / 发动机 ----
        l.add(sw("驾驶", "陡坡缓降", "ADAS.setHDCState", new Runner() {
            public boolean run(int v) { return BydCar.hdc(v == 1); }
        }, new Reader() {
            public String read() {
                int st = BydCar.hdcState();
                return st == 1 ? "开" : (st == 0 ? "关" : (st == 2 ? "无效" : "读不到"));
            }
        }));
        l.add(sw("驾驶", "引擎模拟（行人提示音）", "Engine.setEngineVoiceSimulatorState",
                new Runner() {
                    public boolean run(int v) { return BydCar.engineVoice(v == 1); }
                }, null));

        // ---- 360 / 媒体（非车控，但同样要能一键验） ----
        l.add(act("360/媒体", "启动 360", "com.byd.avc/.AutoVideoActivity", new Runner() {
            public boolean run(int v) { return CmdRun.avcLaunch(App.ctx()); }
        }, null));
        l.add(act("360/媒体", "退出 360", "global back", new Runner() {
            public boolean run(int v) {
                CmdRun.avcExit();
                return true;
            }
        }, null));
        l.add(act("360/媒体", "前视 2D", "AVC 3001", new Runner() {
            public boolean run(int v) {
                DpadAvcService.sendAvc(3001);
                return true;
            }
        }, null));
        l.add(act("360/媒体", "后视 2D", "AVC 3002", new Runner() {
            public boolean run(int v) {
                DpadAvcService.sendAvc(3002);
                return true;
            }
        }, null));
        l.add(act("360/媒体", "2D ⇄ 3D 切换", "AVC 3016", new Runner() {
            public boolean run(int v) {
                return Avc3d.toggle();
            }
        }, null));
        l.add(act("360/媒体", "播放 / 暂停", "AudioManager 媒体键", new Runner() {
            public boolean run(int v) {
                Actions.mediaPlayPause();
                return true;
            }
        }, null));

        // ---- 语音（小迪 TTS）：三条通道分别验，看哪条在出声 ----
        l.add(act("语音", "小迪 AIDL 通道念一句", "BydTts relay (com.byd.autovoice.tts)",
                new Runner() {
                    public boolean run(int v) {
                        return CmdRun.speakPrivate("按键助手，小迪通道测试");
                    }
                }, new Reader() {
                    public String read() { return CmdRun.ttsReport(); }
                }));
        l.add(act("语音", "底包广播念一句（MAP_TTS）",
                "com.byd.autovoice/.broadreceiver.TTSReceiver（root 发送）", new Runner() {
                    public boolean run(int v) {
                        // 手动验证走「带 rc」的版本，页面下面能看到 rc 和耗时
                        return BydTts.speakBroadcastVerified(App.ctx(), "按键助手，广播通道测试");
                    }
                }, new Reader() {
                    public String read() { return CmdRun.ttsReport(); }
                }));
        l.add(act("语音", "标准 TTS（自动挑 BYD 引擎）", "TextToSpeech + TTS_SERVICE",
                new Runner() {
                    public boolean run(int v) {
                        return CmdRun.speakStdOnly("按键助手，系统语音测试");
                    }
                }, new Reader() {
                    public String read() { return CmdRun.ttsReport(); }
                }));
        l.add(act("语音", "自动（推荐：先私有再标准）", "CmdRun.speak", new Runner() {
            public boolean run(int v) {
                CmdRun.speak("按键助手，自动通道测试");
                return true;
            }
        }, new Reader() {
            public String read() { return CmdRun.ttsReport(); }
        }));
        l.add(act("语音", "查看语音通道状态", "TTS 诊断", new Runner() {
            public boolean run(int v) {
                return true;
            }
        }, new Reader() {
            public String read() { return CmdRun.ttsReport(); }
        }));
        return l;
    }

    /** 四个座位的加热 / 通风（0 关，1~3 档） */
    private static void seat(List<Item> l, String who, final int area) {
        l.add(range("座椅", who + "加热", "Setting.setSeatHeatingState", 0, 3, 1,
                new Runner() {
                    public boolean run(int v) { return BydCar.seatHeat(area, v); }
                }, null));
        l.add(range("座椅", who + "通风", "Setting.setSeatVentilatingState", 0, 3, 1,
                new Runner() {
                    public boolean run(int v) { return BydCar.seatVentilate(area, v); }
                }, null));
    }

    /** 车窗目标开度（0~100%）：SDK 没有对应设备方法，只能写 TARGET_POSITION 这个 feature */
    private static void windowPos(List<Item> l, String who, final int area) {
        if (!BydCar.windowPercentSupported(area)) {
            return;
        }
        l.add(range("门窗", who + "车窗位置%", "Bodywork.WINDOW_TARGET_POSITION_SET",
                0, 100, 50, new Runner() {
                    public boolean run(int v) { return BydCar.windowPercent(area, v); }
                }, new Reader() {
                    public String read() {
                        return BydCar.getLabel(BydCar.BODY, "getWindowOpenPercent", 1, area) + "%";
                    }
                }));
    }

    /** EV/HEV 回读：仪表显示模式（编码不一定等于写入常量，只作参考） */
    private static String evLabel() {
        int v = BydCar.energyModeState();
        return v < 0 ? "读不到" : (v + "（仪表显示值）");
    }
}
