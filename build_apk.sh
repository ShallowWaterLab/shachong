#!/usr/bin/env bash
# 打包 APK。工具链都在 toolchain/ 里，不碰用户真实配置目录。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
T="$ROOT/toolchain"
export JAVA_HOME="$T/jdk" ANDROID_HOME="$T/android-sdk"
export ANDROID_USER_HOME="$T/android-user" GRADLE_USER_HOME="$T/gradle-home"
export PATH="$JAVA_HOME/bin:$PATH"
# 版本号：从 2026-01-01 起的分钟数，单调递增，不用额外记状态
# 也可以事先指定（比如开发日志里要写上这一版的版本号）：PHONE_CLAUDE_VC=… PHONE_CLAUDE_VN=… ./build_apk.sh
export PHONE_CLAUDE_VC=${PHONE_CLAUDE_VC:-$(( ($(date -u +%s) - $(date -u -d 2026-01-01 +%s)) / 60 ))}
export PHONE_CLAUDE_VN=${PHONE_CLAUDE_VN:-$(date +%Y.%m.%d-%H%M)}
# 正式签名钥匙和密码（权限 600，不分发）。两个文件丢了任何一个，已装的 App 就再也不能覆盖升级，要另外备份。
# 也可以用环境变量指定别处的：PHONE_CLAUDE_KEYSTORE=钥匙文件 PHONE_CLAUDE_KS_PASS=密码（别名固定是 phoneclaude）
if [ -z "${PHONE_CLAUDE_KEYSTORE:-}" ]; then
  export PHONE_CLAUDE_KEYSTORE="$T/signing/release.jks"
  [ -s "$T/signing/release.pass" ] || { echo "没有签名密码文件：$T/signing/release.pass，停止打包"; exit 1; }
  PHONE_CLAUDE_KS_PASS="$(cat "$T/signing/release.pass")"
fi
export PHONE_CLAUDE_KS_PASS="${PHONE_CLAUDE_KS_PASS:?设置了 PHONE_CLAUDE_KEYSTORE 就要同时设置 PHONE_CLAUDE_KS_PASS}"
[ -s "$PHONE_CLAUDE_KEYSTORE" ] || { echo "没有签名钥匙：$PHONE_CLAUDE_KEYSTORE，停止打包（不会改用 debug 钥匙）"; exit 1; }
cd "$ROOT/app"
[ -x ./gradlew ] || "$T/gradle-8.11.1/bin/gradle" wrapper --gradle-version 8.11.1 -q
env -u XDG_CONFIG_HOME -u XDG_DATA_HOME -u XDG_STATE_HOME -u XDG_CACHE_HOME \
  ./gradlew --no-daemon -q assembleRelease "$@"
if [ "${NO_PUBLISH:-}" = 1 ]; then
  echo "APK（未发布）: $ROOT/app/app/build/outputs/apk/release/app-release.apk  版本 $PHONE_CLAUDE_VN ($PHONE_CLAUDE_VC)"
  echo "检查没问题后运行 ./deploy/publish_apk.sh 发布给手机"
  exit 0
fi
"$ROOT/deploy/publish_apk.sh"
exit 0
