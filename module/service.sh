#!/system/bin/sh
# bydCustomKeys（原 dpadavc v2.5）：无障碍全功能版（360 视角 + 自定义按键 + 指令集）+ root 看门狗（近零占用，不做按键转发）
#
# 架构：
#   - 按键识别/手势判断/动作执行全部在无障碍 app 内（persistent priv-app，AMS 杀进程自动重启）
#   - 本脚本只做三件事：
#     1) 开机：电池白名单 + 确认无障碍已启用 + 强制全新绑定一次
#     2) 每 30s 检查 app 心跳（/data/data/.../files/hb）
#     3) 心跳过期(>90s)或状态为 UNBOUND -> force-stop + settings 重写触发全新绑定
#        （BYD AMS 死绑定 bug 的唯一实测有效解法）
#   - 纯 shell 实现，不依赖 paste 等可能缺失的 toybox 命令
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

# 从当前列表剔除 dpadavc，结果写入全局 $cleaned（纯 shell，兼容 toybox）
strip_self(){
    cur=$(settings get secure enabled_accessibility_services 2>/dev/null)
    [ "$cur" = "null" ] && cur=""
    cleaned=""
    OLDIFS=$IFS
    IFS=':'
    for part in $cur; do
        case "$part" in
            ""|*dpadavc*) continue ;;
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

until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 5

# 电池优化白名单 + 后台限制解除（防杀第一层补充）
dumpsys deviceidle whitelist "+$PKG" >/dev/null 2>&1
cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
cmd appops set "$PKG" START_FOREGROUND allow >/dev/null 2>&1

# BYD 开放平台车控权限：空调等 set 接口是运行时权限，root 直接授予，用户无感。
# 权限名不存在的车机（非 BYD / 未开放）会静默失败，不影响其他功能。
grant_byd() {
    for p in BYDAUTO_AC_COMMON BYDAUTO_AC_GET BYDAUTO_AC_SET \
             BYDAUTO_SETTING_COMMON BYDAUTO_SETTING_GET BYDAUTO_SETTING_SET \
             BYDAUTO_BODYWORK_COMMON BYDAUTO_BODYWORK_GET BYDAUTO_BODYWORK_SET \
             BYDAUTO_ENERGY_COMMON BYDAUTO_ENERGY_GET BYDAUTO_ENERGY_SET \
             BYDAUTO_LIGHT_COMMON BYDAUTO_LIGHT_GET BYDAUTO_LIGHT_SET \
             BYDAUTO_DOORLOCK_COMMON BYDAUTO_DASH_COMMON \
             BYDAUTO_PANORAMA_COMMON; do
        pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
    done
    # 导入导出兜底要写 Download，给了就不用在界面上弹权限框
    for p in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
        pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
    done
    # 导入导出兜底要写 Download，给了就不用在界面上弹权限框
    for p in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
        pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1
    done
    # 个别系统把动态权限做成 appop，兜底再放一次
    cmd appops set "$PKG" android:write_settings allow >/dev/null 2>&1
}

grant_byd

# 开机后强制全新绑定一次（解决休眠唤醒/快速启停后的死绑定，同时确保已启用）
rebind

# 心跳看门狗：每 30s 检查；>90s 过期或 UNBOUND -> rebind
while :; do
    sleep 30
    now=$(date +%s)
    hb=$(cat "$HB" 2>/dev/null)
    ts=${hb%% *}
    st=${hb#* }
    if [ -z "$ts" ]; then
        # 从未写过心跳：进程可能没起来，尝试 rebind 唤醒
        log "heartbeat missing, rebind to wake"
        rebind
        continue
    fi
    age=$((now - ts / 1000))
    if [ "$st" != "BOUND" ] || [ $age -gt 90 ]; then
        log "heartbeat stale (state=$st age=${age}s), rebind"
        rebind
    fi
done
