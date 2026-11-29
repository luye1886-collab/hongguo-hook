#!/usr/bin/env bash
# 手工构建红果净化模块 APK（无 Gradle、无 Android Studio）
# 依赖: openjdk-17-jdk-headless, aapt(apt), build-tools 里的 d8.jar/apksigner.jar, platform android.jar
set -e
cd "$(dirname "$0")"

JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}
PATH="$JAVA_HOME/bin:$PATH"

BT=${BT:-/tmp/tools/bt/android-14}
ANDROID_JAR=${ANDROID_JAR:-/tmp/tools/plat/android-34/android.jar}
XP=${XP:-/tmp/xposed82.jar}
BUILD=build
OUT=$BUILD/out

rm -rf "$BUILD"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "[1/6] 编译 Java"
find app/src/main/java -name '*.java' > "$BUILD/sources.txt"
javac -nowarn -encoding UTF-8 -source 11 -target 11 \
  -classpath "$ANDROID_JAR:$XP" \
  -d "$OUT/classes" @"$BUILD/sources.txt"

echo "[2/6] d8 → classes.dex"
find "$OUT/classes" -name '*.class' > "$BUILD/classes.txt"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 26 --lib "$ANDROID_JAR" \
  --output "$OUT/dex" @"$BUILD/classes.txt"

echo "[3/6] aapt 打包（manifest + assets）"
# aapt v1 需要 manifest 里带 package 属性；Gradle 用 namespace，这里现场补一份
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.fujiang.hongguo" android:versionCode="1" android:versionName="1.0">|' \
  app/src/main/AndroidManifest.xml > "$BUILD/AndroidManifest.xml"

aapt package -f \
  -M "$BUILD/AndroidManifest.xml" \
  -I "$ANDROID_JAR" \
  -A app/src/main/assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  -F "$OUT/unsigned.apk"

echo "[4/6] 注入 classes.dex（存储+对齐）"
python3 tools/inject_dex.py "$OUT/unsigned.apk" "$OUT/dex/classes.dex" "$OUT/pre.apk"

echo "[5/6] 签名"
if [ ! -f "$BUILD/debug.keystore" ]; then
  keytool -genkeypair -keystore "$BUILD/debug.keystore" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=RedGuo Hook, O=Fujiang, C=CN" >/dev/null 2>&1
fi
java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$BUILD/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --min-sdk-version 26 --max-sdk-version 34 \
  --out "$OUT/hongguo-hook.apk" "$OUT/pre.apk"

echo "[6/6] 校验"
java -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT/hongguo-hook.apk" | head -4
aapt dump badging "$OUT/hongguo-hook.apk" | head -6
ls -la "$OUT/hongguo-hook.apk"
echo "[OK] 产物: $OUT/hongguo-hook.apk"
