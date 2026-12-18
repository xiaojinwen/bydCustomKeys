#!/system/bin/sh
# ============================================================
# bydCustomKeys 车机探针 v1
#
# 用途：一次采齐后续开发要依赖的真实事实（系统版本、语音引擎白名单、
#       无障碍是否真连上、模块脚本状态、TTS 转发日志、su 授权），
#       避免「实现完到车上才发现某个假设不成立，白改一版」。
#
# 用法：
#   车机上（root）：sh /data/local/tmp/car_probe.sh
#   开发机一条命令：bash tools/probe.sh   （自动 push → su 执行 → 存 probe_report.txt）
#
# 纯 sh + toybox 兼容，不用 bash 语法。
# ============================================================
PKG=com.xiaojw.bydCustomKeys
TTS=com.byd.autovoice.tts
AV=com.byd.autovoice
MOD=/data/adb/modules/bydcustomkeys
OUT=/data/local/tmp/dpadavc_probe.txt
TMPDEX=/data/local/tmp/_tts_probe.dex

: > "$OUT"
say() { echo "$@" >> "$OUT"; }
sec() { echo "" >> "$OUT"; echo "===== $1 =====" >> "$OUT"; }

sec "1. 系统"
say "model=$(getprop ro.product.model)"
say "android=$(getprop ro.build.version.release) sdk=$(getprop ro.build.version.sdk)"
say "build_id=$(getprop ro.build.display.id)"
say "incremental=$(getprop ro.build.version.incremental)"
say "boot_completed=$(getprop sys.boot_completed) ce_available=$(getprop sys.user.0.ce_available)"
say "now_ms=$(date +%s)000"

sec "2. 安装状态"
say "self_path=$(pm path $PKG 2>/dev/null | tr '\n' ' ')"
say "self_ver=$(dumpsys package $PKG 2>/dev/null | grep -m1 versionName | tr -d ' \r' )"
say "tts_path=$(pm path $TTS 2>/dev/null | tr '\n' ' ')"
say "tts_ver=$(dumpsys package $TTS 2>/dev/null | grep -m1 versionName | tr -d ' \r')"
say "autovoice_ver=$(dumpsys package $AV 2>/dev/null | grep -m1 versionName | tr -d ' \r')"

sec "3. 语音引擎 dex 白名单（现扫 APK，不靠记忆）"
TTSAPK=$(pm path $TTS 2>/dev/null | head -1 | sed 's/^package://')
if [ -n "$TTSAPK" ] && [ -f "$TTSAPK" ]; then
    unzip -p "$TTSAPK" classes.dex > "$TMPDEX" 2>/dev/null
    if [ -s "$TMPDEX" ]; then
        for name in com.byd.launchermap com.example.testdemo2 com.byd.autovoice; do
            say "dex_has_$name=$(grep -a -c "$name" "$TMPDEX")"
        done
        say "dex_has_BydTtsEngine=$(grep -a -c BydTtsEngine "$TMPDEX")"
        say "dex_has_ttsText=$(grep -a -c ttsText "$TMPDEX")"
        say "dex_has_TtsEngineManager=$(grep -a -c TtsEngineManager "$TMPDEX")"
    else
        say "解压 dex 失败：$TTSAPK"
    fi
    rm -f "$TMPDEX"
else
    say "TTS APK 未找到（pm path $TTS 为空）"
fi

sec "4. 无障碍与心跳"
say "enabled_a11y=$(settings get secure enabled_accessibility_services)"
say "a11y_master=$(settings get secure accessibility_enabled)"
say "hb=$(cat /data/data/$PKG/files/hb 2>/dev/null)"
say "dumpsys_a11y_hits=$(dumpsys accessibility 2>/dev/null | grep -c 'dpadavc')"

sec "5. 模块目录"
say "modules=$(ls /data/adb/modules 2>/dev/null | tr '\n' ' ')"
if [ -d "$MOD" ]; then
    say "module_prop_ver=$(grep -m1 '^version=' $MOD/module.prop 2>/dev/null | tr -d '\r')"
    for f in service.sh customize.sh post-fs-data.sh uninstall.sh; do
        if [ -f "$MOD/$f" ]; then
            raw=$(wc -c < "$MOD/$f" 2>/dev/null | tr -d ' ')
            noncr=$(tr -d '\r' < "$MOD/$f" 2>/dev/null | wc -c | tr -d ' ')
            if [ "$raw" = "$noncr" ]; then crlf=0; else crlf=1; fi
            say "$f size=$raw crlf=$crlf"
        fi
    done
    say "--- bydCustomKeys.log tail ---"
    tail -12 "$MOD/bydCustomKeys.log" 2>/dev/null >> "$OUT"
else
    say "模块目录不存在：$MOD"
fi

sec "6. TTS 转发日志（ttsrelay.log）"
if [ -f "/data/data/$PKG/files/ttsrelay.log" ]; then
    tail -25 "/data/data/$PKG/files/ttsrelay.log" >> "$OUT"
else
    say "(无 ttsrelay.log —— 还没触发过播报，或 relay 进程没起来)"
fi

sec "7. su / Magisk"
say "su_id=$(su -c id 2>/dev/null | head -1)"
say "magisk=$(magisk -v 2>/dev/null)"
say "self_has_su_grant=$(su -c 'echo yes' 2>/dev/null)"

sec "8. 引擎侧日志（最近 4000 行）"
logcat -d -t 4000 2>/dev/null | grep -a -E 'BydTtsEngineImpl|当前应用没有权限|BydTtsRelay|startTts' | tail -30 >> "$OUT"
say "denied_count=$(logcat -d -t 4000 2>/dev/null | grep -a -c '当前应用没有权限')"

echo "报告已写入 $OUT"
cat "$OUT"
