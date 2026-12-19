#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 module/ 目录打成可刷入的 Magisk 模块 zip。

为什么不用「右键压缩 / zip -r」：
  Windows 上的压缩工具和 git 的 autocrlf 会把 .sh / update-binary 写成 CRLF，
  Magisk 的安装器用 sh 执行这些脚本，行尾的 \r 会让 `#!/sbin/sh\r`、
  `$MODPATH\r` 之类的参数全部带脏字符，表现就是「刷入异常 / 刷完没效果」。
  这里打包前强制做一次 LF 归一化，并在写 zip 时再兜一次底。

用法：
  python tools/pack_module.py [--apk 路径]
默认读取 module/system/priv-app/bydCustomKeys/bydCustomKeys.apk，
输出到仓库 dist/ 目录（dist/dpadavc-按键助手-vX.Y.Z.zip）。
"""
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
MOD = os.path.join(ROOT, "module")
APK_REL = os.path.join("system", "priv-app", "bydCustomKeys", "bydCustomKeys.apk")
# 产物放到仓库内 dist/，随项目一起管理
OUT_DIR = os.path.join(ROOT, "dist")

# 需要按文本处理（转 LF）的文件
TEXT_EXT = {".sh", ".prop"}
# 需要可执行位的文件（Magisk 用 sh 执行，但保持规范）
EXEC_NAMES = {"customize.sh", "service.sh", "post-fs-data.sh", "uninstall.sh",
              "update-binary"}


def read_prop(key):
    path = os.path.join(MOD, "module.prop")
    with open(path, "rb") as f:
        raw = f.read().replace(b"\r\n", b"\n").decode("utf-8")
    for line in raw.splitlines():
        if line.startswith(key + "="):
            return line.split("=", 1)[1].strip()
    return "unknown"


def iter_files():
    for base, dirs, files in os.walk(MOD):
        dirs.sort()
        for name in sorted(files):
            if name == ".gitkeep":
                continue
            full = os.path.join(base, name)
            rel = os.path.relpath(full, MOD).replace("\\", "/")
            yield rel, full


def main():
    version = read_prop("version")
    os.makedirs(OUT_DIR, exist_ok=True)
    out = os.path.join(OUT_DIR, "dpadavc-按键助手-%s.zip" % version)

    apk = os.path.join(MOD, APK_REL)
    if not os.path.exists(apk):
        sys.exit("缺少 APK：%s\n先跑 gradlew assembleRelease 并把产物拷进来" % apk)

    crlf_bad = []
    entries = 0
    tmp = out + ".tmp"
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for rel, full in iter_files():
            ext = os.path.splitext(rel)[1].lower()
            name = os.path.basename(rel)
            # update-binary 没有扩展名，但同样是 shell 文本，必须走 LF + 0755
            is_text = ext in TEXT_EXT or name == "update-binary"
            if is_text:
                with open(full, "rb") as f:
                    data = f.read().replace(b"\r\n", b"\n").replace(b"\r", b"\n")
                if b"\r" in data:
                    crlf_bad.append(rel)
                # 脚本统一 0755，其余 0644
                mode = 0o755 if (name in EXEC_NAMES or ext == ".sh") else 0o644
                info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
                info.external_attr = (0o100000 | mode) << 16
                info.compress_type = zipfile.ZIP_DEFLATED
                z.writestr(info, data)
            else:
                # 二进制（apk）原样写入
                info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
                info.external_attr = (0o100000 | 0o644) << 16
                info.compress_type = zipfile.ZIP_DEFLATED
                with open(full, "rb") as f:
                    z.writestr(info, f.read())
            entries += 1

    if crlf_bad:
        os.remove(tmp)
        sys.exit("仍有 CRLF，拒绝出包：%s" % ", ".join(crlf_bad))

    if os.path.exists(out):
        os.remove(out)
    os.replace(tmp, out)

    size = os.path.getsize(out)
    print("OK  %s" % out)
    print("    版本 %s / %d 个条目 / %.1f MB" % (version, entries, size / 1048576.0))
    # 自检：重新读一遍，确认脚本没有 CRLF、update-binary 在
    with zipfile.ZipFile(out) as z:
        names = z.namelist()
        for must in ("module.prop", "META-INF/com/google/android/update-binary",
                     "META-INF/com/google/android/updater-script"):
            if must not in names:
                sys.exit("缺少必需文件：%s" % must)
        for n in names:
            if os.path.splitext(n)[1].lower() in TEXT_EXT or os.path.basename(n) == "update-binary":
                if b"\r" in z.read(n):
                    sys.exit("打包后仍含 CRLF：%s" % n)
        if z.read("META-INF/com/google/android/updater-script").strip() != b"#MAGISK":
            sys.exit("updater-script 内容必须是 #MAGISK")
    print("    自检通过：脚本全 LF、META-INF 完整")


if __name__ == "__main__":
    main()
