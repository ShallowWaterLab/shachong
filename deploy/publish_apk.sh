#!/usr/bin/env bash
# 把最近一次打包的 APK 发布给手机（在线升级）：复制到 dist/，写 version.json。
# 版本号从 APK 里读，和打包时一致。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
T="$ROOT/toolchain"
SRC="$ROOT/app/app/build/outputs/apk/release/app-release.apk"
[ -f "$SRC" ] || { echo "还没有打包好的 APK：$SRC"; exit 1; }
BADGING=$("$T/android-sdk/build-tools/35.0.0/aapt2" dump badging "$SRC" | sed -n 1p)
PHONE_CLAUDE_VC=$(echo "$BADGING" | sed -E "s/.*versionCode='([0-9]+)'.*/\1/")
PHONE_CLAUDE_VN=$(echo "$BADGING" | sed -E "s/.*versionName='([^']*)'.*/\1/")
mkdir -p "$ROOT/dist"
# 先放好 APK 再写 version.json：手机看到新版本号时，对应的包一定已经在了
cp "$SRC" "$ROOT/dist/.SuishenShachong.apk.tmp"
mv "$ROOT/dist/.SuishenShachong.apk.tmp" "$ROOT/dist/SuishenShachong.apk"
SHA=$(sha256sum "$ROOT/dist/SuishenShachong.apk" | cut -d' ' -f1)
SIZE=$(stat -c %s "$ROOT/dist/SuishenShachong.apk")
printf '{"versionCode": %s, "versionName": "%s", "apk": "SuishenShachong.apk", "sha256": "%s", "size": %s}\n' \
  "$PHONE_CLAUDE_VC" "$PHONE_CLAUDE_VN" "$SHA" "$SIZE" > "$ROOT/dist/.version.json.tmp"
mv "$ROOT/dist/.version.json.tmp" "$ROOT/dist/version.json"
echo "APK: $ROOT/dist/SuishenShachong.apk  版本 $PHONE_CLAUDE_VN ($PHONE_CLAUDE_VC)，已发布，手机打开 App 会提示升级"
