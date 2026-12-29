#!/system/bin/sh
# bydCustomKeys（原 dpadavc）：无障碍全功能版（360 视角 + 自定义按键 + 指令集）+ root 看门狗
#
# 架构：
#   - 按键识别/手势判断/动作执行全部在无障碍 app 内（persistent priv-app，AMS 杀进程自动重启）
#   - 本脚本只做三件事：
#     1) 开机：电池白名单 + BYD 车控权限 + 确保无障碍真正绑定（不是「写进设置」就算完）
#     2) 每 30s 检查 app 心跳（/data/data/.../files/hb）
#     3) 心跳过期(>90s) -> force-stop + settings 重写触发全新绑定
#        （BYD AMS 死绑定 bug 的唯一实测有效解法）
#   - 纯 shell 实现，不依赖 paste 等可能缺失的 toybox 命令
#
# 注意：本文件必须是 LF 换行。CRLF 会让 sh 把 "\r" 当成参数的一部分，脚本直接跑不起来
#       （历史版本就是栽在 CRLF 上，表现为「模块刷进去了但开机不自启」）。
PKG=com.xiaojw.bydCustomKeys
SVC="$PKG/com.xiaojw.dpadavc.DpadAvcService"
HB="/data/data/$PKG/files/hb"
MODDIR=${0%/*}
LOG="$MODDIR/bydCustomKeys.log"

log(){
    echo "[$(date '+%m-%d %H:%M:%S')] $*" >> "$LOG"
    if [ "$(wc -c < "$LOG" 2>/dev/null)" -gt 65536 ]; then
        tail -c 32768 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
    fi
}

# 从当前列表剔除自己，结果写入全局 $cleaned（纯 shell，兼容 toybox）
strip_self(){
    cur=$(settings get secure enabled_accessibility_services 2>/dev/null)
    [ "$cur" = "null" ] && cur=""
    cleaned=""
    OLDIFS=$IFS
    IFS=':'
    for part in $cur; do
        case "$part" in
            ""|*bydCustomKeys*|*dpadavc*) continue ;;
        esac
        if [ -z "$cleaned" ]; then
            cleaned="$part"
        else
            cleaned="$cleaned:$part"
        fi
    done
    IFS=$OLDIFS
}

# 全新绑定（实测有效的修复动作）：移除 -> force-stop -> 再加入
rebind(){
    log "rebind: force-stop + settings rewrite"
    strip_self
    am force-stop "$PKG" 2>/dev/null
    settings put secure enabled_accessibility_services "$cleaned"
    sleep 2
    if [ -n "$cleaned" ]; then
        new="$cleaned:$SVC"
    else
        new="$SVC"
    fi
    settings put secure enabled_accessibility_services "$new"
    settings put secure accessibility_enabled 1
    log "rebind done: $new"
}

# 心跳年龄（秒）；没有心跳文件时返回一个很大的数
hb_age(){
    hb=$(cat "$HB" 2>/dev/null)
    ts=${hb%% *}
    if [ -z "$ts" ]; then
        echo 999999
        return
    fi
    echo $(( $(date +%s) - ts / 1000 ))
}

# 真正连上才罢休：最多 6 轮，每轮 rebind 后等 8s 再读心跳
ensure_bound(){
    n=0
    while [ $n -lt 6 ]; do
        age=$(hb_age)
        if [ "$age" -le 30 ]; then
            log "bind ok (hb age=${age}s)"
            return 0
        fi
        n=$((n + 1))
        log "bind retry $n/6 (hb age=${age}s)"
        rebind
        sleep 8
    done
    log "bind failed after 6 retries"
    return 1
}

# ---- 等系统起完、等用户解锁：data 没解锁时 pm / settings 会直接失败 ----
i=0
until [ "$(getprop sys.boot_completed)" = "1" ] || [ $i -ge 120 ]; do
    sleep 2
    i=$((i + 1))
done
i=0
while [ "$(getprop sys.user.0.ce_available)" != "true" ] && [ $i -lt 30 ]; do
    sleep 2
    i=$((i + 1))
done
log "boot ready (waited ${i}x2s for user unlock)"

# 电池优化白名单 + 后台限制解除（防杀第一层补充）
dumpsys deviceidle whitelist "+$PKG" >/dev/null 2>&1
cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
cmd appops set "$PKG" START_FOREGROUND allow >/dev/null 2>&1

# BYD 开放平台车控权限：空调/设置/车身/能量/充电的 set 接口都是运行时权限，root 直接授予。
# 权限名不存在的车机（非 BYD / 未开放）会静默失败，不影响其他功能。
grant_byd() {
    for p in BYDAUTO_AC_COMMON BYDAUTO_AC_GET BYDAUTO_AC_SET \
             BYDAUTO_SETTING_COMMON BYDAUTO_SETTING_GET BYDAUTO_SETTING_SET \
             BYDAUTO_BODYWORK_COMMON BYDAUTO_BODYWORK_GET BYDAUTO_BODYWORK_SET \
             BYDAUTO_ENERGY_COMMON BYDAUTO_ENERGY_GET BYDAUTO_ENERGY_SET \
             BYDAUTO_CHARGING_COMMON BYDAUTO_CHARGING_GET BYDAUTO_CHARGING_SET \
             BYDAUTO_ENGINE_COMMON BYDAUTO_ENGINE_GET BYDAUTO_ENGINE_SET \
             BYDAUTO_INSTRUMENT_COMMON BYDAUTO_INSTRUMENT_GET BYDAUTO_INSTRUMENT_SET \
             BYDAUTO_LIGHT_COMMON BYDAUTO_LIGHT_GET BYDAUTO_LIGHT_SET \
             BYDAUTO_DOOR_LOCK_COMMON BYDAUTO_DOOR_LOCK_GET BYDAUTO_DOOR_LOCK_SET \
             BYDAUTO_POWER_GET BYDAUTO_POWER_SET \
             BYDAUTO_STATISTIC_COMMON BYDAUTO_STATISTIC_GET \
             BYDAUTO_GEARBOX_COMMON BYDAUTO_GEARBOX_GET BYDAUTO_SPECIAL_GET \
             BYDAUTO_ADAS_GET BYDAUTO_ADAS_SET \
             BYDAUTO_PANORAMA_COMMON BYDAUTO_PANORAMA_GET BYDAUTO_PANORAMA_SET; do
        pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
    done
    # 导入导出兜底要写 Download，给了就不用在界面上弹权限框
    for p in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
        pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
    done
    # 小迪语音的签名权限：拿不到也没关系（TTS 会退回 root 发广播），授上就直接走本进程广播
    pm grant "$PKG" "com.byd.autovoice.permission.tts" >/dev/null 2>&1
    # 个别系统把动态权限做成 appop，兜底再放一次
    cmd appops set "$PKG" android:write_settings allow >/dev/null 2>&1
}

grant_byd

# 开机确保真的连上（解决休眠唤醒/快速启停后的死绑定，同时确保已启用）
ensure_bound

# 心跳看门狗：每 30s 检查；>90s 过期 -> rebind 并重新等连接
while :; do
    sleep 30
    age=$(hb_age)
    if [ "$age" -gt 90 ]; then
        log "heartbeat stale age=${age}s -> rebind"
        rebind
        sleep 8
        ensure_bound
    fi
done
