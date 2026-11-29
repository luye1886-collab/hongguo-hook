#!/usr/bin/env bash
# 工具链还原脚本：jar 丢失时重新下载并按 MANIFEST.sha256 校验
# 用法: ./fetch.sh [--force]
set -e
cd "$(dirname "$0")"

FORCE=0
[ "$1" = "--force" ] && FORCE=1

need() {
    local f="$1"
    if [ -f "$f" ] && [ "$FORCE" = "0" ]; then
        echo "[=] $f 已存在，跳过"
        return 1
    fi
    return 0
}

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

if need android-34.jar; then
    echo "[*] 下载 platform-34-ext7 …"
    curl -sL -o "$TMP/platform.zip" https://dl.google.com/android/repository/platform-34-ext7_r01.zip
    unzip -o -q "$TMP/platform.zip" 'android-34/android.jar' -d "$TMP"
    cp "$TMP/android-34/android.jar" android-34.jar
fi

if need d8.jar || need apksigner.jar; then
    echo "[*] 下载 build-tools r34 …"
    curl -sL -o "$TMP/bt.zip" https://dl.google.com/android/repository/build-tools_r34-linux.zip
    unzip -o -q "$TMP/bt.zip" 'android-14/lib/d8.jar' 'android-14/lib/apksigner.jar' -d "$TMP"
    [ -f d8.jar ] || cp "$TMP/android-14/lib/d8.jar" d8.jar
    [ -f apksigner.jar ] || cp "$TMP/android-14/lib/apksigner.jar" apksigner.jar
fi

if need xposed-api-82.jar; then
    echo "[*] 下载 xposed api-82 …"
    curl -sL -o xposed-api-82.jar https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar
fi

echo "[*] 校验："
sha256sum -c MANIFEST.sha256
echo "[OK] 工具链就绪"
