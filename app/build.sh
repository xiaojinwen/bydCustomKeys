#!/bin/bash
# dpadavc v2.12.1 构建脚本：aapt2 + javac + d8 + apksigner（全程离线）
set -eo pipefail
BASE="E:/car/work/dpadavc24/app"
BT="C:/Users/23123/AppData/Local/Android/Sdk/build-tools/35.0.0"
AJ="C:/Users/23123/AppData/Local/Android/Sdk/platforms/android-34/android.jar"
JDK="C:/Users/23123/.workbuddy/binaries/jdk/jdk-17.0.20.1+1/bin"
KS="E:/car/work/freeflow/debug.keystore"

cd "$BASE"
rm -rf build
mkdir -p build/classes build/dex build/gen

echo "=== 1/6 aapt2 compile"
"$BT/aapt2.exe" compile --dir res -o build/res.zip

echo "=== 2/6 aapt2 link"
"$BT/aapt2.exe" link -o build/base.apk \
    -I "$AJ" \
    --manifest AndroidManifest.xml \
    --java build/gen \
    --min-sdk-version 26 --target-sdk-version 33 \
    --version-code 28 --version-name 2.12.1 \
    build/res.zip

echo "=== 3/6 javac"
find build/gen -name "*.java" > build/sources.txt
find src -name "*.java" >> build/sources.txt
"$JDK/javac.exe" -source 8 -target 8 -encoding UTF-8 -nowarn \
    -cp "$AJ" -d build/classes @build/sources.txt 2>&1 | grep -v "bootstrap class path\|warning" || true

echo "=== 4/6 d8"
find build/classes -name "*.class" > build/classlist.txt
"$JDK/java.exe" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
    --lib "$AJ" --min-api 26 --output build/dex @build/classlist.txt 2>&1 | tail -5

echo "=== 5/6 package dex"
cd build
python -c "
import zipfile
zin = zipfile.ZipFile('base.apk','r')
with zipfile.ZipFile('unsigned.apk','w',zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        zout.writestr(item, zin.read(item.filename))
    zout.write('dex/classes.dex','classes.dex')
zin.close()
"

echo "=== 6/6 zipalign + sign"
"$BT/zipalign.exe" -f -p 4 unsigned.apk aligned.apk
"$JDK/java.exe" -jar "$BT/lib/apksigner.jar" sign \
    --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --out DpadAvc.apk aligned.apk
"$JDK/java.exe" -jar "$BT/lib/apksigner.jar" verify DpadAvc.apk | head -2
ls -l DpadAvc.apk
echo "BUILD DONE"
