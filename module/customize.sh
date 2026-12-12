SKIPUNZIP=0
set_perm_recursive $MODPATH 0 0 0755 0644
set_perm $MODPATH/system/priv-app/bydCustomKeys/bydCustomKeys.apk 0 0 0644

PKG=com.xiaojw.bydCustomKeys

# 仅在存在 /data/app 安装副本时移除，避免它遮挡 system priv-app 版（persistent 生效前提）。
# 注意：不再无条件 pm uninstall，避免升级时把用户的按键配置一起清掉。
if pm path $PKG 2>/dev/null | grep -q "/data/app"; then
    pm uninstall $PKG >/dev/null 2>&1 || true
fi

# BYD 开放平台车控权限（空调 set 接口是运行时权限）。升级安装时 app 已在运行，
# 这里先授一次让车控指令立刻可用；开机后 service.sh 会再兜底一次。
for perm in BYDAUTO_AC_COMMON BYDAUTO_AC_GET BYDAUTO_AC_SET; do
    pm grant $PKG android.permission.$perm >/dev/null 2>&1
done
