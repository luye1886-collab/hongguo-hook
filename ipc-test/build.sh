#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export LANG=C.UTF-8 LC_ALL=C.UTF-8
BT=/root/破甲版/hongguo-hook/toolchain
AJ=$BT/android-34.jar; D8=$BT/d8.jar; SIGN=$BT/apksigner.jar; XP=$BT/xposed-api-82.jar
KS=/root/破甲版/hongguo-hook/keystore/redguo-debug.keystore
OUT=build; rm -rf $OUT; mkdir -p $OUT/classes $OUT/dex
find src -name '*.java' > $OUT/sources.txt
javac -encoding UTF-8 -nowarn -source 11 -target 11 -cp "$AJ:$XP" -d $OUT/classes @$OUT/sources.txt
find $OUT/classes -name '*.class' > $OUT/classes.txt
java -cp "$D8" com.android.tools.r8.D8 --min-api 26 --lib "$AJ" --output $OUT/dex @$OUT/classes.txt
aapt package -f -M AndroidManifest.xml -I "$AJ" -A assets --min-sdk-version 26 --target-sdk-version 34 -F $OUT/unsigned.apk
python3 /root/破甲版/hongguo-hook/tools/inject_dex.py $OUT/unsigned.apk $OUT/dex/classes.dex $OUT/pre.apk
java -jar "$SIGN" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --min-sdk-version 26 --max-sdk-version 34 --out $OUT/ipc-test.apk $OUT/pre.apk
aapt dump badging $OUT/ipc-test.apk | head -2
sha256sum $OUT/ipc-test.apk
