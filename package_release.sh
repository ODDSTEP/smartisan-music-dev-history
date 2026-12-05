#!/usr/bin/env bash
# ============================================================
# 统一出包脚本：版本标识单点来自 gradle.properties 的 music.buildLabel。
# 用法：在 /workspace/_work_1419 下执行  ./package_release.sh
# 产出的 zip/apk 文件名前缀 == 日志头 build= == gradle.properties 标识，三者永不打架。
# 每次出包只需改 gradle.properties 的 music.buildLabel 一处。
# ============================================================
set -euo pipefail

cd "$(dirname "$0")"

LABEL="$(grep -E '^music\.buildLabel=' gradle.properties | head -1 | cut -d= -f2-)"
if [[ -z "$LABEL" ]]; then
  echo "错误：gradle.properties 未定义 music.buildLabel" >&2
  exit 1
fi

# 1.4.24 起 versionName 固定在 build.gradle.kts，APK 文件名随之为 ChuiziMusic-1.4.24.apk。
# 这里动态取，避免每次改版本号还要回来改脚本（v24 就因硬编码踩过找不到包）。
APK="$(ls -t app/build/outputs/apk/release/ChuiziMusic-*.apk 2>/dev/null | head -1)"
if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "错误：找不到 app/build/outputs/apk/release/ChuiziMusic-*.apk，请先 ./gradlew assembleRelease" >&2
  exit 1
fi

# [1.4.35·签名校验闸门] 1.4.33 曾把 app-debug.apk 塞进交付包（debug 签名 CN=Android Debug），
# 用户覆盖安装报冲突、只能卸载重装。这里出包前强制校验签名：必须是正式证书 Chuizi Music，
# 绝不能是 debug；签名不符直接中止，杜绝再次发错包。
APKSIGNER="/opt/android-sdk/build-tools/36.0.0/apksigner"
if [[ ! -x "$APKSIGNER" ]]; then
  APKSIGNER="$(command -v apksigner || true)"
fi
if [[ -z "$APKSIGNER" || ! -x "$APKSIGNER" ]]; then
  echo "错误：找不到 apksigner，无法校验签名，中止出包" >&2
  exit 1
fi
CERT_INFO="$("$APKSIGNER" verify --print-certs "$APK" 2>&1 || true)"
echo "===签名校验==="
echo "$CERT_INFO" | grep -iE 'Signer|SHA-256|DN' | head -6
if echo "$CERT_INFO" | grep -qi 'Android Debug'; then
  echo "错误：$APK 是 DEBUG 签名（CN=Android Debug），禁止出包！" >&2
  exit 1
fi
if ! echo "$CERT_INFO" | grep -qi 'Chuizi'; then
  echo "错误：$APK 不是正式签名（未找到 CN=Chuizi Music），疑似签错证书，中止出包！" >&2
  exit 1
fi
echo "签名校验通过（正式证书）。"

echo "整改标识：$LABEL"
cp "$APK" "/workspace/${LABEL}.apk"
rm -f "/workspace/${LABEL}.zip"
( cd /tmp && zip -q -j "/workspace/${LABEL}.zip" "/workspace/${LABEL}.apk" )

echo "===交付物==="
ls -la "/workspace/${LABEL}.apk" "/workspace/${LABEL}.zip"
echo "===zip内容==="
unzip -l "/workspace/${LABEL}.zip"
