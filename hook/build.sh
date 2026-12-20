#!/usr/bin/env bash
# 构建 SysTrace 审计台 APK（同时打包 LSPosed Hook 与 assets/xposed_init）
#
# 依赖：
#   - Android SDK：build-tools 35.0.0、platforms/android-35/android.jar
#   - JDK 17（javac / keytool）
#   - libs/xposed-api-82.jar（已随仓库提供）
#
# 可选环境变量：
#   ANDROID_HOME         Android SDK 根目录（或 ANDROID_SDK_ROOT）
#   ANDROID_BUILD_TOOLS  指定 build-tools 目录
#   ANDROID_JAR          指定 android.jar
#   JAVA_HOME            指定 JDK 目录
#   KEYSTORE             签名 keystore 路径；不设置则输出未签名 APK
#   KS_PASS              keystore 密码
#   KEY_ALIAS            key 别名
#   KEY_PASS             key 密码（不填则沿用 KS_PASS）
#
# 用法：
#   bash hook/build.sh [输出 APK 路径]
# 默认输出到 dist/SysTrace-7.10.apk

set -euo pipefail

ROOT=$(cd "$(dirname "$0")" && pwd)
OUT_ARG=${1:-"$ROOT/../dist/SysTrace-7.10.apk"}
mkdir -p "$(dirname "$OUT_ARG")"
OUT="$(cd "$(dirname "$OUT_ARG")" && pwd)/$(basename "$OUT_ARG")"

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [ -z "$SDK" ]; then
    echo "错误：请设置 ANDROID_HOME 或 ANDROID_SDK_ROOT 指向 Android SDK" >&2
    exit 1
fi

BT=${ANDROID_BUILD_TOOLS:-$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)}
PLAT=${ANDROID_JAR:-"$SDK/platforms/android-35/android.jar"}
if [ -z "$BT" ] || [ ! -x "$BT/aapt2" ]; then
    echo "错误：找不到 aapt2，请设置 ANDROID_BUILD_TOOLS" >&2
    exit 1
fi
if [ ! -f "$PLAT" ]; then
    echo "错误：找不到 android.jar：$PLAT" >&2
    exit 1
fi
if [ -d "${JAVA_HOME:-}/bin" ]; then
    JAVAC="$JAVA_HOME/bin/javac"
else
    JAVAC=$(command -v javac || true)
fi
if [ -z "$JAVAC" ] || [ ! -x "$JAVAC" ]; then
    echo "错误：找不到 javac，请安装 JDK 17 并设置 JAVA_HOME" >&2
    exit 1
fi
XPOSED_API=${XPOSED_API_JAR:-"$ROOT/libs/xposed-api-82.jar"}
if [ ! -f "$XPOSED_API" ]; then
    echo "错误：找不到 Xposed API jar：$XPOSED_API" >&2
    exit 1
fi

cd "$ROOT"
rm -rf build/res_flat build/gen build/classes build/dex build/unsigned.apk build/aligned.apk
mkdir -p build/res_flat build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res_flat
"$BT/aapt2" link -o build/unsigned.apk -I "$PLAT" \
    --manifest AndroidManifest.xml -A assets --java build/gen \
    build/res_flat/*.flat --auto-add-overlay

find src build/gen -name '*.java' > build/srcs.txt
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$PLAT" -cp "$PLAT:$XPOSED_API" \
    -d build/classes @build/srcs.txt

find build/classes -name '*.class' > build/classes.list
"$BT/d8" --lib "$PLAT" --min-api 26 --output build/dex $(cat build/classes.list)
(cd build && zip -q -j unsigned.apk dex/classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

# 打包自检：确保 Hook 入口与资源都在 APK 中
unzip -l build/aligned.apk | grep -q 'assets/xposed_init' || { echo "错误：APK 缺少 assets/xposed_init" >&2; exit 1; }
unzip -l build/aligned.apk | grep -q 'classes.dex' || { echo "错误：APK 缺少 classes.dex" >&2; exit 1; }

if [ -n "${KEYSTORE:-}" ]; then
    : "${KS_PASS:?设置了 KEYSTORE 但缺少 KS_PASS}"
    : "${KEY_ALIAS:?设置了 KEYSTORE 但缺少 KEY_ALIAS}"
    "$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" \
        --ks-key-alias "$KEY_ALIAS" --key-pass "pass:${KEY_PASS:-$KS_PASS}" \
        --out "$OUT" build/aligned.apk
else
    cp -f build/aligned.apk "$OUT"
    echo "提示：未设置 KEYSTORE，已输出未签名 APK（安装前需自行 apksigner 签名）。"
fi

echo "构建完成：$OUT"
ls -l "$OUT"