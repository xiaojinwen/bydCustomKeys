#!/bin/bash
# ============================================================
# 开发机一键跑「车机探针」：
#   bash tools/probe.sh
# 自动 adb push car_probe.sh → su 执行 → 把报告存成 probe_report.txt
# 报告里就是后续开发要依赖的事实（语音白名单、无障碍状态、模块脚本、TTS 日志）。
#
# 前置：车机已连上 adb（或经 FRP 端口），且 Magisk 已给 adb shell 授过 su。
# ============================================================
set -u
cd "$(dirname "$0")/.." || exit 1

ADB="${ADB:-adb}"
if ! command -v "$ADB" >/dev/null 2>&1; then
    for c in \
        "${ANDROID_HOME:-}/platform-tools/adb" \
        "${ANDROID_SDK_ROOT:-}/platform-tools/adb" \
        "$LOCALAPPDATA/Android/Sdk/platform-tools/adb" \
        "C:/Users/23123/AppData/Local/Android/Sdk/platform-tools/adb"; do
        if [ -x "$c" ]; then ADB="$c"; break; fi
    done
fi
if ! command -v "$ADB" >/dev/null 2>&1 && [ ! -x "$ADB" ]; then
    echo "[x] 找不到 adb，请设 ADB=/path/to/adb 或把 platform-tools 加进 PATH"
    exit 1
fi

# Windows Git Bash 会把 /data/local/tmp 当本地路径改写，必须关掉
export MSYS_NO_PATHCONV=1

state=$("$ADB" get-state 2>&1 | tr -d '\r')
if [ "$state" != "device" ]; then
    echo "[x] adb 没有可用设备：$state"
    echo "    先确认车机 adb 已连上（adb devices），或按需做端口转发"
    exit 1
fi

echo "[1/3] push car_probe.sh"
"$ADB" push tools/car_probe.sh /data/local/tmp/car_probe.sh >/dev/null || exit 1

echo "[2/3] 在车机上以 root 执行"
"$ADB" shell "su -c 'sh /data/local/tmp/car_probe.sh'" > probe_report.txt 2>&1

if [ ! -s probe_report.txt ]; then
    echo "[x] 报告为空：可能是 su 未授权，或脚本没跑起来"
    echo "    可手动试：adb shell su -c 'sh /data/local/tmp/car_probe.sh'"
    exit 1
fi

echo "[3/3] 已保存 probe_report.txt（$(wc -l < probe_report.txt | tr -d ' ') 行）"
echo "----------------------------------------"
# 只摘关键几行，全文自己打开看
grep -E "^(model|android|build_id|self_ver|tts_ver|dex_has_|enabled_a11y|a11y_master|hb|su_id|denied_count|module_prop_ver|service.sh)" probe_report.txt | sed 's/^/  /'
echo "----------------------------------------"
echo "完整报告：$(pwd)/probe_report.txt —— 直接发回即可"
