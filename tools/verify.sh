#!/bin/bash
# 臂伴本地验收:单测 + debug/release 包。
# 模拟器安装不放在这里,避免没开模拟器时把构建判失败。
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -z "${JAVA_HOME:-}" ]]; then
  JAVA_HOME="$(/usr/libexec/java_home -v 20 2>/dev/null || /usr/libexec/java_home)"
  export JAVA_HOME
fi

./gradlew testDebugUnitTest assembleDebug assembleRelease
echo "verify ok"
echo "debug apk: app/build/outputs/apk/debug/app-debug.apk"
echo "release apk: app/build/outputs/apk/release/app-release.apk"
