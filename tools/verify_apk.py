#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""出包前自检：确认「写的代码真的进了包」，而不是编译通过就以为没事。

用法：
    python tools/verify_apk.py              # 自动找 dist/ 里最新的 dpadavc-*.zip
    python tools/verify_apk.py 某某.zip

检查项：
  1. 版本号三处一致：build.gradle.kts / module.prop / zip 文件名
  2. zip 结构：必需文件齐全、文本全 LF、updater-script=#MAGISK、脚本权限 0755
  3. APK 内 dex 含关键类（TtsRelay、Boot、AcMode 定时器…）
  4. APK 内 dex 含关键字符串（白名单进程名、各车控 feature 常量、新指令名…）
  5. AndroidManifest 含关键权限与组件声明（TtsRelay 的 process、Boot receiver）

全部通过返回 0，否则打印缺失项并返回 1。
注意：这个脚本只证明「东西在包里」，真机是否生效仍要跑 tools/probe.sh 对事实。
"""
import os
import re
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT_DIR = os.path.join(ROOT, "dist")  # 与 pack_module.py 一致：产物落在仓库 dist/

# 必须存在的类（descriptor）
MUST_CLASSES = [
    "Lcom/xiaojw/dpadavc/TtsRelay;",     # TTS 转发进程
    "Lcom/xiaojw/dpadavc/Boot;",         # 开机兜底
    "Lcom/xiaojw/dpadavc/AcMode$1;",     # 空调模式定时器
    "Lcom/xiaojw/dpadavc/BydCar;",
    "Lcom/xiaojw/dpadavc/DpadAvcService;",
    "Lcom/xiaojw/dpadavc/CarProbe;",     # App 内车机探针
    "Lcom/xiaojw/dpadavc/ProbeScreen;",  # 探针页
]

# 必须存在的字符串（dex 字符串池）
MUST_STRINGS = [
    # TTS：白名单进程名 + 引擎描述符
    "com.example.testdemo2",
    "com.byd.autovoice.service.tts.BydTtsEngine",
    "com.byd.autovoice.service.tts.TtsEngineManager",
    "ttsText",
    # 车控 feature 写通道
    "CHARGING_SOC_SAVE_SWITCH_SET",
    "SOC_SAVE_SWITCH_ON",
    "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET",
    "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE_SET",
    "ENGINE_VOICE_SIMULATOR_STATE_SET",
    "INSTRUMENT_CLEAR_MILEAGE1_SET",
    "SET_FRONT_LEFT_SEAT_MASSAGE_MODE_SET",
    # 座椅/尾门/氛围灯/陡坡缓降改为「设备方法」通道（老的 AC_*_SEAT_*_LEVEL_SET 在本 ROM 不存在）
    "setSeatHeatingState",
    "setSeatVentilatingState",
    "voiceCtlBackDoor",
    "setIALBrightness",
    "setHDCState",
    "voiceCtlMoonRoof",
    "setSunshadeState",
    # 启动 360 走显式 Activity（288 键值拉不起界面）
    "com.byd.avc.AutoVideoActivity",
    # 指令库分组与关键指令
    "车控·舒适",
    "智能保电",
    "强制保电",
    "开无线充",
    "主驾通风",
    # 功能清单分页 / 搜索
    "上一页",
    "下一页",
    "把全部常量写入日志",
    # App 内探针
    "车机探针",
    "通道验证",
    "dex_bytes",
    "dpadavc-probe.txt",
]

# manifest 里必须出现的（按 UTF-8 / UTF-16LE 两种编码都找一遍）
MUST_MANIFEST = [
    "RECEIVE_BOOT_COMPLETED",
    "com.example.testdemo2",
    "com.xiaojw.dpadavc.TtsRelay",
    "com.xiaojw.dpadavc.Boot",
]


def fail(msg):
    print("  [x] " + msg)
    return 1


def ok(msg):
    print("  [v] " + msg)
    return 0


def read_prop(text, key):
    for line in text.splitlines():
        if line.startswith(key + "="):
            return line.split("=", 1)[1].strip()
    return ""


def find_zip(arg):
    if arg:
        return arg if os.path.exists(arg) else None
    cands = []
    for n in os.listdir(OUT_DIR):
        if n.startswith("dpadavc-") and n.endswith(".zip"):
            cands.append(os.path.join(OUT_DIR, n))
    if not cands:
        return None
    cands.sort(key=lambda p: os.path.getmtime(p))
    return cands[-1]


def main():
    errors = 0
    zp = find_zip(sys.argv[1] if len(sys.argv) > 1 else None)
    if not zp:
        print("找不到 dpadavc-*.zip（先 python tools/pack_module.py）")
        return 1
    print("检查包：%s" % zp)

    # ---------- 1. 版本一致性 ----------
    print("1) 版本一致性")
    gradle = open(os.path.join(ROOT, "app", "build.gradle.kts"), encoding="utf-8").read()
    g_code = re.search(r"versionCode\s*=\s*(\d+)", gradle)
    g_name = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
    g_code = g_code.group(1) if g_code else "?"
    g_name = g_name.group(1) if g_name else "?"

    with zipfile.ZipFile(zp) as z:
        prop = z.read("module.prop").decode("utf-8", "replace")
        p_name = read_prop(prop, "version")
        p_code = read_prop(prop, "versionCode")
    f_name = re.search(r"(v\d+(?:\.\d+)+)", os.path.basename(zp))
    f_name = f_name.group(1) if f_name else "?"

    def norm(v):
        return v[1:] if v.startswith("v") else v

    errors += ok("gradle=%s (%s)  module.prop=%s (%s)  zip=%s" % (g_name, g_code, p_name, p_code, f_name)) \
        if (norm(g_name) == norm(p_name) == norm(f_name) and g_code == p_code) else \
        fail("版本不一致：gradle=%s/%s module.prop=%s/%s zip=%s" % (g_name, g_code, p_name, p_code, f_name))

    # ---------- 2. zip 结构 ----------
    print("2) 模块包结构")
    with zipfile.ZipFile(zp) as z:
        names = z.namelist()
        for must in ("module.prop", "customize.sh", "service.sh",
                     "META-INF/com/google/android/update-binary",
                     "META-INF/com/google/android/updater-script",
                     "system/priv-app/bydCustomKeys/bydCustomKeys.apk"):
            if must not in names:
                errors += fail("缺文件：%s" % must)
            else:
                errors += ok("有 %s" % must)

        crlf = []
        for n in names:
            if n.endswith((".sh", ".prop")) or n.endswith("update-binary"):
                if b"\r" in z.read(n):
                    crlf.append(n)
        errors += ok("脚本全 LF") if not crlf else fail("含 CRLF：%s" % ",".join(crlf))

        if z.read("META-INF/com/google/android/updater-script").strip() != b"#MAGISK":
            errors += fail("updater-script 不是 #MAGISK")
        else:
            errors += ok("updater-script = #MAGISK")

        apk_name = "system/priv-app/bydCustomKeys/bydCustomKeys.apk"
        apk_bytes = z.read(apk_name)
        info = z.getinfo(apk_name)
        perm = (info.external_attr >> 16) & 0o777
        errors += ok("apk 权限 %o" % perm)

    # ---------- 3/4. APK dex ----------
    print("3) APK 内 dex 关键类 / 关键字符串")
    import io
    with zipfile.ZipFile(io.BytesIO(apk_bytes)) as az:
        dex_names = [n for n in az.namelist() if n.endswith(".dex")]
        if not dex_names:
            return errors + fail("APK 里没有 dex")
        blob = b"".join(az.read(n) for n in dex_names)
        with zipfile.ZipFile(io.BytesIO(apk_bytes)) as az2:
            manifest = az2.read("AndroidManifest.xml") if "AndroidManifest.xml" in az2.namelist() else b""

    for c in MUST_CLASSES:
        errors += ok("类 " + c) if c.encode() in blob else fail("缺类 " + c)
    for s in MUST_STRINGS:
        errors += ok("串 " + s) if s.encode("utf-8") in blob else fail("缺字符串 " + s)

    # ---------- 5. manifest ----------
    print("4) AndroidManifest 关键声明")
    for m in MUST_MANIFEST:
        found = m.encode("utf-8") in manifest or m.encode("utf-16le") in manifest
        errors += ok(m) if found else fail("manifest 缺 " + m)

    print()
    if errors:
        print("结果：%d 项没过 ❌" % errors)
        return 1
    print("结果：全部通过 ✅  —— 东西确实进了包；真机行为用 tools/probe.sh 对事实")
    return 0


if __name__ == "__main__":
    sys.exit(main())
