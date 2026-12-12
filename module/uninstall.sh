#!/system/bin/sh
# 该脚本由 Magisk 在移除模块时执行，回滚 service.sh 写入的持久设置
COMP="com.xiaojw.bydCustomKeys/com.xiaojw.dpadavc.DpadAvcService"
COMP_SHORT="com.xiaojw.bydCustomKeys/.DpadAvcService"

enabled=$(settings get secure enabled_accessibility_services 2>/dev/null)
[ "$enabled" = "null" ] && enabled=""

# 仅当列表里确实含本组件时才回滚，避免影响用户后续的其他无障碍服务
found=0
case ":$enabled:" in
    *":$COMP:"*|*":$COMP_SHORT:"*) found=1 ;;
esac
[ "$found" = "0" ] && exit 0

# 纯 shell 逐个剔除本组件并重建列表（兼容 toybox，不依赖 paste/grep -x）
cleaned=""
OLDIFS=$IFS
IFS=':'
for part in $enabled; do
    [ "$part" = "$COMP" ] && continue
    [ "$part" = "$COMP_SHORT" ] && continue
    if [ -z "$cleaned" ]; then
        cleaned="$part"
    else
        cleaned="$cleaned:$part"
    fi
done
IFS=$OLDIFS

if [ -z "$cleaned" ]; then
    settings put secure enabled_accessibility_services null 2>/dev/null
    settings put secure accessibility_enabled 0 2>/dev/null
else
    settings put secure enabled_accessibility_services "$cleaned" 2>/dev/null
fi
