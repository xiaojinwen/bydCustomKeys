#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
车控调用静态校验器。

把 BydCar/Cmd/CmdRun 里每一处反射车控调用，逐条对照 ROM 里反编译出来的
android.hardware.bydauto.* 真值：
  1) 设备类里有没有这个 public 方法、参数个数对不对（find() 是精确匹配 argc 的，
     个数不对就永远调不到，属于「日志一句没有、车上毫无反应」的隐形失败）
  2) feature 常量名在 BYDAutoFeatureIds（含内部类）里存不存在；并检查
     BydCar.featId() 搜索的内部类名单是否覆盖它（漏了就等于找不到）
  3) 权限名是否在 AndroidManifest 与 module/service.sh 里
  4) 方法里的取值校验（if (x < a || x > b) ... return -2147482645）打印出来，
     方便核对我们的 clamp/映射

用法： wsl -e python3 tools/verify_carcontrol.py
输出： 控制台 + .workbuddy/research/carcontrol-report.md
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SDK_SRC = os.path.join(ROOT, ".workbuddy", "research", "sdk", "src", "sources")
REPO_JAVA = os.path.join(ROOT, "app", "src", "main", "java", "com", "xiaojw", "dpadavc")
MANIFEST = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
SERVICE_SH = os.path.join(ROOT, "module", "service.sh")
OUT_MD = os.path.join(ROOT, ".workbuddy", "research", "carcontrol-report.md")

# 设备常量（BydCar 里的 static final String AC/BODY/...）-> 全类名
DEV_CONST = {
    "AC": "android.hardware.bydauto.ac.BYDAutoAcDevice",
    "BODY": "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice",
    "LIGHT": "android.hardware.bydauto.light.BYDAutoLightDevice",
    "DOOR": "android.hardware.bydauto.doorlock.BYDAutoDoorLockDevice",
    "SETTING": "android.hardware.bydauto.setting.BYDAutoSettingDevice",
    "MEDIA": "android.hardware.bydauto.mediacenter.BYDAutoMediaCenterDevice",
    "GEARBOX": "android.hardware.bydauto.gearbox.BYDAutoGearboxDevice",
    "ENERGY": "android.hardware.bydauto.energy.BYDAutoEnergyDevice",
    "PANO": "android.hardware.bydauto.panorama.BYDAutoPanoramaDevice",
    "ADAS": "android.hardware.bydauto.adas.BYDAutoADASDevice",
    "POWER": "android.hardware.bydauto.power.BYDAutoPowerDevice",
    "STAT": "android.hardware.bydauto.statistic.BYDAutoStatisticDevice",
    "CHARGER": "android.hardware.bydauto.charger.BYDAutoChargerDevice",
    "CHARGING": "android.hardware.bydauto.charging.BYDAutoChargingDevice",
    "INSTRUMENT": "android.hardware.bydauto.instrument.BYDAutoInstrumentDevice",
    "ENGINE": "android.hardware.bydauto.engine.BYDAutoEngineDevice",
    "SPECIAL": "android.hardware.bydauto.special.BYDAutoSpecialDevice",
}

# 设备常量 -> BYDAutoDeviceFeaturesMap 内部类（白名单）
MAP_INNER = {
    "AC": "AcMap", "BODY": "BodyworkMap", "LIGHT": "LightMap", "DOOR": "DoorMap",
    "SETTING": "SettingMap", "MEDIA": "MediaMap", "GEARBOX": "GearboxMap",
    "ENERGY": "EnergyMap", "PANO": "PanoramaMap", "ADAS": "AdasMap",
    "POWER": "PowerMap", "STAT": "StatisticMap", "CHARGER": "ChargerMap",
    "CHARGING": "ChargingMap", "INSTRUMENT": "InstrumentMap", "ENGINE": "EngineMap",
    "SPECIAL": "SpecialMap",
}

# BydCar.featId() 会去翻的内部类名单（漏一个就可能「常量找不到」）
FEATID_INNER = {"Energy", "Charging", "Setting", "Bodywork", "Ac", "Light", "Power"}

# 我们在这些方法里实际传什么（人工维护，报告里与 SDK 校验并排显示，方便一眼比对）
OUR_VALUES = {
    "setMoonRoofState": "0 或 21~100（% 夹到 [21,100]，0 单独放行）",
    "voiceCtlMoonRoof": "1 开 / 2 关 / 5 透气",
    "setSunshadeState": "0~100 百分比",
    "voiceCtlSunshadePanel": "1 收起 / 2 展开",
    "setIALColor": "0~31",
    "setIALBrightness": "0~5（SDK 再 +1 发 1~6）",
    "setIALArea": "1 前 / 2 后 / 3 全",
    "setSeatHeatingState": "seat 1~4，state = UI档位+1（1~4）",
    "setSeatVentilatingState": "seat 1~4，state = UI档位+1（1~4）",
    "voiceCtlBackDoor": "1 开 / 2 停 / 3 关",
    "setBackDoorOpenedHeight": "15~100",
    "resetMileage": "target 1/2，value 固定 1",
    "setDoorLock": "1 锁 / 0 解锁",
    "setSteerAssis": "1/2（写后回读自动纠正语义）",
    "setBacklightBrightness": "1~22",
    "setBacklightModeState": "mode 1 自动 / 2 联动，state 0 关",
    "setHDCState": "1 开 / 0 关",
    "setSocSaveSwitch": "1 智能 / 2 强制",
    "setOperationMode": "ECONOMY/SPORT/NORMAL = 1/2/3（SDK 内部再重映射）",
    "setAcWindLevel": "1~7",
    "setAcTemperature": "17~33 摄氏",
    "setBodyWindowCtrlState": "area 1~4，state 1~5",
    "setAllWindowState": "四个窗同一 state",
    "setSOCTarget": "15~70",
    "setAcDefrostState": "area/state 组合",
}


def read(p):
    with open(p, "r", encoding="utf-8", errors="replace") as f:
        return f.read()


def find_sdk_file(fqcn):
    rel = fqcn.replace(".", os.sep) + ".java"
    p = os.path.join(SDK_SRC, rel)
    if os.path.exists(p):
        return p
    # 内部类 / 不同目录：全盘找同名
    base = fqcn.split(".")[-1] + ".java"
    for dirpath, _, files in os.walk(SDK_SRC):
        if base in files:
            return os.path.join(dirpath, base)
    return None


class SdkClass:
    def __init__(self, fqcn):
        self.fqcn = fqcn
        p = find_sdk_file(fqcn)
        self.path = p
        self.text = read(p) if p else ""
        self.methods = {}   # name -> set(argc)
        self.sigs = {}      # (name, argc) -> 参数类型串
        self.consts = {}    # NAME -> 值表达式（public static final int）
        self.set_perm = None
        self.get_perm = None
        self.constraints = {}  # name -> [约束行]
        if self.text:
            self._parse()

    def _parse(self):
        t = self.text
        for m in re.finditer(
                r"public\s+(?:final\s+)?(?:static\s+)?(?:synchronized\s+)?"
                r"(?:int|void|boolean|double|float|long|String|byte\[\]|int\[\]|float\[\]|double\[\]|[A-Za-z0-9_$.\[\]]+)\s+"
                r"([A-Za-z0-9_]+)\s*\(([^)]*)\)", t):
            name, params = m.group(1), m.group(2).strip()
            if params == "":
                argc = 0
            else:
                # 按逗号切（忽略泛型里的逗号：这里没有泛型参数）
                argc = len([x for x in params.split(",") if x.strip()])
            self.methods.setdefault(name, set()).add(argc)
            self.sigs[(name, argc)] = params
        # 权限：反编译出来的多是 `return CHARGING_SET_PERM;`，要再查常量定义
        def perm_of(method):
            m = re.search(method + r"\(\)\s*\{([^}]*)\}", t)
            if not m:
                return None
            body = m.group(1)
            lit = re.search(r'"([^"]+)"', body)
            if lit:
                return lit.group(1)
            ident = re.search(r"return\s+([A-Z0-9_]+)\s*;", body)
            if ident:
                d = re.search(r'String\s+' + ident.group(1) + r'\s*=\s*"([^"]+)"', t)
                if d:
                    return d.group(1)
            return None

        self.set_perm = perm_of("getSetPermission")
        self.get_perm = perm_of("getGetPermission")
        for m in re.finditer(
                r"public\s+static\s+final\s+int\s+([A-Za-z0-9_]+)\s*(=\s*([^;]+))?;", t):
            self.consts[m.group(1)] = (m.group(3) or "").strip()
        # 取值校验：按大括号精确切方法体，只看「真正下发之前」的 if 条件
        for m in re.finditer(
                r"public\s+int\s+([A-Za-z0-9_]+)\s*\(([^)]*)\)\s*\{", t):
            name = m.group(1)
            body = _brace_body(t, m.end() - 1)
            if not body:
                continue
            # 截到下发给 super 之前（校验都写在前面）
            cut = len(body)
            for marker in ("super.set(", "super.get(", "super.setMedia"):
                i = body.find(marker)
                if 0 <= i < cut:
                    cut = i
            head = body[:cut]
            conds = []
            for c in re.finditer(r"if\s*\(([^)]*)\)", head):
                cond = " ".join(c.group(1).split())
                if len(cond) < 160 and "return" not in head[c.end():c.end() + 3]:
                    # 只留「不满足就 return」的那类
                    tail = head[c.end():c.end() + 90]
                    if "return" not in tail:
                        continue
                    conds.append(cond)
            if conds:
                self.constraints.setdefault(name, []).extend(conds[:4])

    def has(self, name, argc):
        return argc in self.methods.get(name, set())


class FeatureIds:
    def __init__(self):
        p = find_sdk_file("android.hardware.bydauto.BYDAutoFeatureIds")
        self.text = read(p) if p else ""
        self.top = {}      # name -> 表达式
        self.inner = {}    # inner -> {name: expr}
        if not self.text:
            return
        # 顶层字段： public static final int NAME = ...
        for m in re.finditer(r"public\s+static\s+final\s+int\s+([A-Z0-9_]+)\s*(=\s*([^;]+))?;", self.text):
            self.top[m.group(1)] = (m.group(3) or "").strip()
        # 内部类区块粗切
        for m in re.finditer(r"(?:static\s+)?(?:final\s+)?class\s+([A-Za-z0-9_]+)\s*\{", self.text):
            inner = m.group(1)
            depth = 1
            i = m.end()
            while i < len(self.text) and depth > 0:
                if self.text[i] == '{':
                    depth += 1
                elif self.text[i] == '}':
                    depth -= 1
                i += 1
            body = self.text[m.end():i]
            d = {}
            for mm in re.finditer(r"public\s+static\s+final\s+int\s+([A-Z0-9_]+)\s*(=\s*([^;]+))?;", body):
                d[mm.group(1)] = (mm.group(3) or "").strip()
            self.inner[inner] = d

    def locate(self, name):
        if name in self.top:
            return ("top", self.top[name])
        for inner, d in self.inner.items():
            if name in d:
                return (inner, d[name])
        return (None, None)


def strip_comments(s):
    s = re.sub(r"/\*.*?\*/", "", s, flags=re.S)
    s = re.sub(r"//[^\n]*", "", s)
    return s


def _brace_body(t, open_brace_pos):
    """从 '{' 的位置做括号配对，返回方法体（不含首尾大括号）"""
    if open_brace_pos >= len(t) or t[open_brace_pos] != "{":
        return ""
    depth = 0
    for i in range(open_brace_pos, len(t)):
        ch = t[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return t[open_brace_pos + 1:i]
    return ""


def split_args(s):
    """按顶层逗号切 Object[]{...} 里的元素"""
    out, depth, cur = [], 0, ""
    for ch in s:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(cur.strip())
            cur = ""
        else:
            cur += ch
    if cur.strip():
        out.append(cur.strip())
    return out


def main():
    if not os.path.isdir(SDK_SRC):
        print("还没反编译 SDK：" + SDK_SRC)
        return 2
    ids = FeatureIds()
    if not ids.text:
        print("找不到 BYDAutoFeatureIds 反编译结果")
        return 2
    manifest = read(MANIFEST) if os.path.exists(MANIFEST) else ""
    service = read(SERVICE_SH) if os.path.exists(SERVICE_SH) else ""

    src = read(os.path.join(REPO_JAVA, "BydCar.java"))
    src_nc = strip_comments(src)

    # 变量 -> 设备类。注意同一个变量名（dev）在不同方法里指的设备不同，
    # 所以不能全局 setdefault，必须「按位置就近取值」。
    assigns = [(m.start(), m.group(1), m.group(2))
               for m in re.finditer(
                   r"([A-Za-z_][A-Za-z0-9_]*)\s*=\s*device\(\s*([A-Z]+)\s*\)", src_nc)]

    def nearest_device(pos, var):
        best = None
        for at, name, cls in assigns:
            if at > pos:
                break
            if name == var:
                best = cls
        if best:
            return best
        # 退一步：往前 1500 字里最近的一次 device(XXX)
        window = src_nc[max(0, pos - 1500):pos]
        cand = re.findall(r"device\(\s*([A-Z]+)\s*\)", window)
        return cand[-1] if cand else None

    checks = []   # (kind, target, ok, detail)

    # ---------- 1. 方法存在性 ----------
    calls = []  # (cls_const, method, argc, 说明)
    for m in re.finditer(r"(?:call|callOk|callAc|invoke)\(\s*([A-Z]+)\s*,\s*new\s+Object\[\]\s*\{(.*?)\}\s*,\s*([^)]*)\)",
                         src_nc, flags=re.S):
        cls = m.group(1)
        argc = len(split_args(m.group(2))) if m.group(2).strip() else 0
        names = re.findall(r'"([^"]+)"', m.group(3))
        for n in names:
            calls.append((cls, n, argc, "call/callOk"))
    # invokeIntMethod(dev, "name", ...) / find(dev.getClass(), "name", argc)
    for m in re.finditer(r'invokeIntMethod\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*,\s*"([^"]+)"', src_nc):
        var, name = m.group(1), m.group(2)
        cls = nearest_device(m.start(), var)
        calls.append((cls or var, name, 1, "invokeIntMethod"))
    for m in re.finditer(r'find\(\s*([A-Za-z_][A-Za-z0-9_]*)\.getClass\(\)\s*,\s*"([^"]+)"\s*,\s*(\d+)\s*\)', src_nc):
        var, name, argc = m.group(1), m.group(2), int(m.group(3))
        cls = nearest_device(m.start(), var)
        calls.append((cls or var, name, argc, "find"))
    for m in re.finditer(r'callGetInt\(\s*([A-Z]+)\s*,\s*"([^"]+)"\s*\)', src_nc):
        calls.append((m.group(1), m.group(2), 0, "callGetInt"))
    # setInt("setXxx", v) -> SETTING 单参
    for m in re.finditer(r'setInt\(\s*"([^"]+)"\s*,', src_nc):
        calls.append(("SETTING", m.group(1), 1, "setInt"))
    # SET_SWITCH 表里的方法名
    for m in re.finditer(r'\{"([^"]+)",\s*"(set[A-Za-z0-9_]+)"\}', src_nc):
        calls.append(("SETTING", m.group(2), 1, "SET_SWITCH"))
    # 运行期自检表 CONTRACT：{DEV, "method", argc, "说明"}
    for m in re.finditer(r'\{\s*([A-Z]+)\s*,\s*"([A-Za-z0-9_]+)"\s*,\s*(\d+)\s*,', src_nc):
        calls.append((m.group(1), m.group(2), int(m.group(3)), "CONTRACT"))

    sdk_cache = {}
    for cls_const, name, argc, kind in calls:
        fq = DEV_CONST.get(cls_const)
        if not fq:
            checks.append(("方法", "%s.%s" % (cls_const, name), False, "设备常量未知：" + cls_const))
            continue
        if fq not in sdk_cache:
            sdk_cache[fq] = SdkClass(fq)
        sdk = sdk_cache[fq]
        if not sdk.text:
            checks.append(("方法", "%s.%s" % (fq.split(".")[-1], name), None, "没反编译到该类"))
            continue
        ok = sdk.has(name, argc)
        detail = ""
        if not ok:
            cand = sorted(sdk.methods.get(name, []))
            if cand:
                detail = "SDK 里同名方法只有 %s 个参数" % "/".join(str(c) for c in cand)
            else:
                close = [n for n in sdk.methods if name.lower() in n.lower()][:4]
                detail = "SDK 里没有该方法" + ("，相近：" + ", ".join(close) if close else "")
        checks.append(("方法", "%s.%s/%d" % (fq.split(".")[-1], name, argc), ok, detail))

    # ---------- 2. feature 常量 ----------
    feats = set()
    for m in re.finditer(r'feature\(\s*[A-Z]+\s*,\s*"([A-Z0-9_]+)"', src_nc):
        feats.add(m.group(1))
    for m in re.finditer(r'featureStrict\(\s*"([A-Z0-9_]+)"', src_nc):
        feats.add(m.group(1))
    for m in re.finditer(r'featId\(\s*"([A-Z0-9_]+)"', src_nc):
        feats.add(m.group(1))
    for m in re.finditer(r'\{\s*"[^"]+"\s*,\s*[A-Z]+\s*,\s*"([A-Z0-9_]+)"\s*\}', src_nc):
        feats.add(m.group(1))
    # featureOnOff(dev, "FEAT", ...) 形式的写口
    for m in re.finditer(r'featureOnOff\(\s*[A-Z]+\s*,\s*"([A-Z0-9_]+)"', src_nc):
        feats.add(m.group(1))
    for f in sorted(feats):
        where, expr = ids.locate(f)
        if where is None:
            checks.append(("feature", f, False, "BYDAutoFeatureIds 里没有此常量"))
        elif where == "top":
            checks.append(("feature", f, True, "顶层常量 = %s" % (expr or "?")))
        else:
            reachable = where in FEATID_INNER
            checks.append(("feature", f, reachable,
                           "在内部类 $%s（featId 搜索名单%s）" % (
                               where, "包含" if reachable else "不含 → 会被判成不存在")))

    # ---------- 3. 权限 ----------
    perms = set()
    for fq, sdk in sdk_cache.items():
        if sdk.set_perm:
            perms.add((fq.split(".")[-1], sdk.set_perm))
        if sdk.get_perm:
            perms.add((fq.split(".")[-1], sdk.get_perm))
    for cls, perm in sorted(perms):
        if perm == "android.permission.BYDAUTO_DOOR_LOCK_COMMON" and cls.startswith("BYDAutoDoorLock"):
            pass
        short = perm.replace("android.permission.", "")
        in_man = short in manifest
        in_svc = short in service
        ok = in_man and in_svc
        detail = []
        if not in_man:
            detail.append("清单未声明")
        if not in_svc:
            detail.append("service.sh 未 grant")
        checks.append(("权限", "%s ← %s" % (short, cls), ok, "；".join(detail)))

    # ---------- 3.5 常量取值（constInt 用到的每个名字） ----------
    const_uses = []   # (device_class, "name1 / name2", 采用的 name, 值 或 None)

    def paren_arg(s, start):
        """从 '(' 前的位置抓出整个调用参数（括号配对），返回 (参数串, 结束位置)"""
        i = s.find("(", start)
        if i < 0:
            return "", start
        depth = 0
        for j in range(i, len(s)):
            if s[j] == "(":
                depth += 1
            elif s[j] == ")":
                depth -= 1
                if depth == 0:
                    return s[i + 1:j], j
        return "", start

    for m in re.finditer(r"constInt\(\s*([A-Z]+)\s*,", src_nc):
        cls_const = m.group(1)
        args, _ = paren_arg(src_nc, m.start())
        # 只收「完整名字」：后面紧跟 + 的是字符串拼接（如 "ENERGY_OPERATION_" + which），跳过
        names = []
        for lit in re.finditer(r'"([^"]+)"', args):
            after = args[lit.end():].lstrip()
            if after.startswith("+"):
                continue
            n = lit.group(1)
            if re.match(r"^[A-Z][A-Z0-9_]{2,}$", n):
                names.append(n)
        if not names:
            continue
        fq = DEV_CONST.get(cls_const)
        if not fq:
            continue
        if fq not in sdk_cache:
            sdk_cache[fq] = SdkClass(fq)
        sdk = sdk_cache[fq]
        picked, val = None, None
        parts = []
        for n in names:
            v = sdk.consts.get(n) if sdk.text else None
            parts.append("%s=%s" % (n, v if v is not None else "缺"))
            if picked is None and v is not None:
                picked, val = n, v
        const_uses.append((fq.split(".")[-1], "<br>".join(parts), picked, val))
        if picked is None:
            checks.append(("常量", "%s: %s" % (fq.split(".")[-1], " / ".join(names)), False,
                           "这几个候选名在设备类里都不存在 → 一定会用代码里的默认值"))

    # ---------- 3.6 feature 白名单（BYDAutoDeviceFeaturesMap） ----------
    map_text = ""
    _p = find_sdk_file("android.hardware.bydauto.BYDAutoDeviceFeaturesMap")
    if _p:
        map_text = read(_p)
    wf_dev = []   # (DEV_CONST, feature_name)
    m_wf = re.search(r"WRITE_FEATURE_DEVICES\s*=\s*\{(.*?)\};", src_nc, flags=re.S)
    if m_wf:
        for mm in re.finditer(r'\{\s*([A-Z]+)\s*,\s*"([A-Z0-9_]+)"\s*\}', m_wf.group(1)):
            wf_dev.append((mm.group(1), mm.group(2)))
    for dev_const, feat in wf_dev:
        inner = MAP_INNER.get(dev_const)
        if not map_text or not inner:
            checks.append(("白名单", "%s ← %s" % (feat, dev_const), None, "没反编译到白名单类"))
            continue
        body = ""
        mm = re.search(r"class\s+" + inner + r"\s*\{", map_text)
        if mm:
            depth, i = 1, mm.end()
            while i < len(map_text) and depth > 0:
                if map_text[i] == '{':
                    depth += 1
                elif map_text[i] == '}':
                    depth -= 1
                i += 1
            body = map_text[mm.end():i]
        ok = (feat in body) if body else None
        checks.append(("白名单", "%s ← %s(%s)" % (feat, dev_const, inner), ok,
                       "" if ok else "白名单集合里没有这个名字 → set 会被 0x80000008 拒掉"))

    # ---------- 4. 取值域提示 ----------
    dom = []
    for name, conds in sorted(sdk_cache.items()):
        pass
    seen = set()
    for fq, sdk in sdk_cache.items():
        for name, conds in sdk.constraints.items():
            key = (fq, name)
            if key in seen:
                continue
            seen.add(key)
            dom.append((fq.split(".")[-1], name, conds))

    # ---------- 输出 ----------
    bad = [c for c in checks if c[2] is False]
    unknown = [c for c in checks if c[2] is None]
    lines = []
    lines.append("# 车控调用静态校验报告\n")
    lines.append("方法检查 %d 条，feature 常量 %d 条，权限 %d 条；**问题 %d 条**，未判定 %d 条。\n" % (
        len([c for c in checks if c[0] == "方法"]),
        len([c for c in checks if c[0] == "feature"]),
        len([c for c in checks if c[0] == "权限"]),
        len(bad), len(unknown)))

    if bad:
        lines.append("## ❌ 需要修的问题\n")
        for kind, target, ok, detail in bad:
            lines.append("- **[%s] %s** —— %s" % (kind, target, detail))
        lines.append("")

    lines.append("## ✅ 方法检查明细\n")
    lines.append("| 调用 | 结论 | SDK 形参 | 说明 |")
    lines.append("|---|---|---|---|")
    sdk_cache_local = sdk_cache
    for kind, target, ok, detail in checks:
        if kind != "方法":
            continue
        mark = "OK" if ok else ("?" if ok is None else "**MISSING**")
        params = ""
        for fq, sdk in sdk_cache_local.items():
            short = fq.split(".")[-1]
            if "|" in "" or True:
                pass
        # target 形如 Class.method/argc
        import re as _re
        mm = _re.match(r"([A-Za-z0-9_]+)\.([A-Za-z0-9_]+)/(\d+)$", target)
        if mm:
            for fq, sdk in sdk_cache_local.items():
                if fq.split(".")[-1] == mm.group(1):
                    params = sdk.sigs.get((mm.group(2), int(mm.group(3))), "")
                    break
        lines.append("| `%s` | %s | `%s` | %s |" % (
            target, mark, params or "—", detail))
    lines.append("")

    lines.append("## feature 常量\n")
    lines.append("| 常量 | 结论 | 位置 / 取值 |")
    lines.append("|---|---|---|")
    for kind, target, ok, detail in checks:
        if kind != "feature":
            continue
        mark = "OK" if ok else ("?" if ok is None else "**BAD**")
        lines.append("| `%s` | %s | %s |" % (target, mark, detail))
    lines.append("")

    lines.append("## 权限\n")
    lines.append("| 权限（← 设备） | 结论 | 说明 |")
    lines.append("|---|---|---|")
    for kind, target, ok, detail in checks:
        if kind != "权限":
            continue
        lines.append("| `%s` | %s | %s |" % (target, "OK" if ok else "**缺**", detail))
    lines.append("")

    lines.append("## 常量取值（constInt 用到的）\n")
    lines.append("| 设备 | 代码里的候选名 | 实际取到 | 值 |")
    lines.append("|---|---|---|---|")
    for cls, name, picked, v in const_uses:
        lines.append("| %s | %s | %s | %s |" % (
            cls, name,
            ("**全都不存在**" if picked is None else "`%s`" % picked),
            ("—" if v is None else "`%s`" % (v or "?"))))
    lines.append("")

    lines.append("## SDK 取值校验（供核对 clamp/映射）\n")
    lines.append("### 本模块实际调用的方法（重点看这张）\n")
    called_pairs = set()
    for cls_const, name, argc, kind in calls:
        fq = DEV_CONST.get(cls_const)
        if fq:
            called_pairs.add((fq, name))
    lines.append("| 设备 | 方法 | SDK 的取值校验（不满足就返 -2147482645） | 我们传什么 |")
    lines.append("|---|---|---|---|")
    for fq, name in sorted(called_pairs):
        sdk = sdk_cache.get(fq)
        conds = (sdk.constraints.get(name) if sdk else None) or []
        our = OUR_VALUES.get(name, "")
        lines.append("| %s | `%s` | %s | %s |" % (
            fq.split(".")[-1], name,
            "<br>".join("`%s`" % c for c in conds) or "（无显式校验）",
            our))
    lines.append("")
    lines.append("### 其它（未调用的方法，留档）\n")
    lines.append("| 设备 | 方法 | 条件 |")
    lines.append("|---|---|---|")
    for cls, name, conds in dom:
        if name in OUR_VALUES:
            continue
        lines.append("| %s | `%s` | %s |" % (cls, name, "<br>".join("`%s`" % c for c in conds)))
    lines.append("")

    text = "\n".join(lines)
    with open(OUT_MD, "w", encoding="utf-8") as f:
        f.write(text)

    print("问题 %d 条，未判定 %d 条；报告：%s" % (len(bad), len(unknown), OUT_MD))
    for kind, target, ok, detail in bad:
        print("  ❌ [%s] %s —— %s" % (kind, target, detail))
    return 0


if __name__ == "__main__":
    sys.exit(main())
