#!/usr/bin/env bash
# ============================================================================
# 红果净化模块 · 构建脚本 v2（治理版）
#
# 与 v1 的差别（v1 备份在 build-scripts/build_apk.sh.v1）：
#   1. 原地构建：直接在工程目录编译，不再依赖 /tmp/hgbuild 的源码副本
#      （中文路径问题用 LANG=C.UTF-8 解决，实测 javac 可正常工作）
#   2. 工具链走工程内 toolchain/，丢失时才回退 /tmp
#   3. 签名密钥固化：keystore/redguo-debug.keystore 必须存在；
#      缺失直接中止，绝不自动生成新密钥（否则后续无法覆盖升级）
#   4. 构建后自动校验签名证书指纹与 versionCode
#   5. 产物只写 build/out/，不覆盖工程根目录下已归档的 APK
#
# 用法:
#   ./build_apk.sh                  # 构建 + 校验
#   VERSION_CODE=17 VERSION_NAME=2.6 ./build_apk.sh
# ============================================================================
set -euo pipefail
cd "$(dirname "$0")"

export LANG=C.UTF-8
export LC_ALL=C.UTF-8

VERSION_CODE="${VERSION_CODE:-16}"
VERSION_NAME="${VERSION_NAME:-2.5}"
PKG_NAME="com.fujiang.hongguo"
EXPECTED_CERT_SHA256="ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03"

# ---------- 依赖定位（工程内优先，/tmp 回退） ----------
pick() {
    local local_path="$1" fallback="$2"
    if [ -f "$local_path" ]; then echo "$local_path"; return; fi
    if [ -f "$fallback" ]; then echo "$fallback"; return; fi
    echo ""
}

ANDROID_JAR="$(pick toolchain/android-34.jar /tmp/tools/plat/android-34/android.jar)"
D8_JAR="$(pick toolchain/d8.jar /tmp/tools/bt/android-14/lib/d8.jar)"
SIGNER_JAR="$(pick toolchain/apksigner.jar /tmp/tools/bt/android-14/lib/apksigner.jar)"
XP_JAR="$(pick toolchain/xposed-api-82.jar /tmp/xposed82.jar)"
KEYSTORE="keystore/redguo-debug.keystore"

for pair in "android.jar:$ANDROID_JAR" "d8.jar:$D8_JAR" "apksigner.jar:$SIGNER_JAR" "xposed-api-82.jar:$XP_JAR"; do
    name="${pair%%:*}"; path="${pair#*:}"
    [ -n "$path" ] || { echo "[FATAL] 缺少 $name：toolchain/ 与 /tmp 都没有。先跑 toolchain/fetch.sh"; exit 1; }
done
[ -f "$KEYSTORE" ] || { echo "[FATAL] 缺少签名密钥 $KEYSTORE —— 不会自动生成，请先从备份恢复"; exit 1; }

command -v aapt    >/dev/null || { echo "[FATAL] 缺少 aapt（apt install aapt）"; exit 1; }
command -v javac   >/dev/null || { echo "[FATAL] 缺少 javac（apt install openjdk-17-jdk-headless）"; exit 1; }

BUILD=build
OUT=$BUILD/out
rm -rf "$BUILD"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "[0/6] 版本: versionCode=$VERSION_CODE versionName=$VERSION_NAME"
echo "      android.jar : $ANDROID_JAR"
echo "      d8.jar      : $D8_JAR"
echo "      apksigner   : $SIGNER_JAR"
echo "      xposed api  : $XP_JAR"
echo "      keystore    : $KEYSTORE"

echo "[1/6] 编译 Java（工程源码原地，无临时副本）"
find app/src/main/java -name '*.java' | sort > "$BUILD/sources.txt"
echo "      源文件 $(wc -l < "$BUILD/sources.txt") 个"
javac -encoding UTF-8 -nowarn -source 11 -target 11 \
    -classpath "$ANDROID_JAR:$XP_JAR" \
    -d "$OUT/classes" @"$BUILD/sources.txt"

echo "[2/6] d8 → classes.dex"
find "$OUT/classes" -name '*.class' > "$BUILD/classes.txt"
java -cp "$D8_JAR" com.android.tools.r8.D8 \
    --min-api 26 --lib "$ANDROID_JAR" \
    --output "$OUT/dex" @"$BUILD/classes.txt"

echo "[3/6] aapt 打包（manifest 现场补 package 属性 + assets）"
sed "s|<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">|<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"$PKG_NAME\" android:versionCode=\"$VERSION_CODE\" android:versionName=\"$VERSION_NAME\">|" \
    app/src/main/AndroidManifest.xml > "$BUILD/AndroidManifest.xml"
RES_ARG=""
[ -d app/src/main/res ] && RES_ARG="-S app/src/main/res"
aapt package -f \
    -M "$BUILD/AndroidManifest.xml" \
    -I "$ANDROID_JAR" \
    -A app/src/main/assets \
    $RES_ARG \
    --min-sdk-version 26 --target-sdk-version 34 \
    -F "$OUT/unsigned.apk"

echo "[4/6] 注入 classes.dex（STORED + 对齐）"
python3 tools/inject_dex.py "$OUT/unsigned.apk" "$OUT/dex/classes.dex" "$OUT/pre.apk"

echo "[5/6] 签名（固定密钥，不生成新密钥）"
java -jar "$SIGNER_JAR" sign \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey \
    --min-sdk-version 26 --max-sdk-version 34 \
    --out "$OUT/hongguo-hook.apk" "$OUT/pre.apk"

echo "[6/6] 校验"
CERT=$(java -jar "$SIGNER_JAR" verify --print-certs "$OUT/hongguo-hook.apk" 2>/dev/null \
       | sed -n 's/^Signer .* SHA-256 digest: //p' | head -1)
BADGING=$(aapt dump badging "$OUT/hongguo-hook.apk" 2>/dev/null | head -1)

echo "      证书 SHA-256 : $CERT"
echo "      期望         : $EXPECTED_CERT_SHA256"
echo "      badging      : $BADGING"

[ "$CERT" = "$EXPECTED_CERT_SHA256" ] || {
    echo "[FATAL] 签名证书与基线不一致！产物不能用于覆盖升级。"
    exit 2
}
case "$BADGING" in
    *"versionCode='$VERSION_CODE'"*) ;;
    *) echo "[FATAL] versionCode 与预期不一致"; exit 3 ;;
esac

echo "      dex sha256   : $(sha256sum "$OUT/dex/classes.dex" | cut -d' ' -f1)"
echo "      apk sha256   : $(sha256sum "$OUT/hongguo-hook.apk" | cut -d' ' -f1)"
echo "[OK] 产物: $OUT/hongguo-hook.apk（未覆盖工程根目录的归档 APK）"
