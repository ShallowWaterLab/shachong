#!/usr/bin/env bash
# 跑 App 的单元测试（不需要手机、模拟器和签名钥匙）。
set -euo pipefail
cd "$(dirname "$0")"
T="$(cd .. && pwd)/toolchain"
export JAVA_HOME="$T/jdk" ANDROID_HOME="$T/android-sdk" ANDROID_USER_HOME="$T/android-user" GRADLE_USER_HOME="$T/gradle-home"
export PATH="$JAVA_HOME/bin:$PATH"
[ -x ./gradlew ] || "$T/gradle-8.11.1/bin/gradle" wrapper --gradle-version 8.11.1 -q
env -u XDG_CONFIG_HOME -u XDG_DATA_HOME -u XDG_STATE_HOME -u XDG_CACHE_HOME \
  ./gradlew --no-daemon -q testDebugUnitTest --rerun-tasks "$@"
python3 -I - <<'P'
import glob, xml.etree.ElementTree as E
n = f = 0
for x in glob.glob("app/build/test-results/testDebugUnitTest/*.xml"):
    r = E.parse(x).getroot(); n += int(r.get("tests")); f += int(r.get("failures")) + int(r.get("errors"))
print(f"单元测试：{n} 项，失败 {f} 项")
P
