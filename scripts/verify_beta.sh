#!/usr/bin/env bash
set -euo pipefail

# 一键本地验证脚本：自动清理环境变量冲突、运行多模块全量单元测试并打包独立测试版 APK（不推送 Git）
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR/android"

unset ANDROID_SDK_ROOT
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
if [ -d "/Users/yueliangmanle/.gradle" ]; then
  export GRADLE_USER_HOME="/Users/yueliangmanle/.gradle"
else
  export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
fi
if [ -d "/opt/homebrew/Cellar/openjdk@17" ]; then
  JDK17="$(find /opt/homebrew/Cellar/openjdk@17 -maxdepth 5 -name Home -type d | head -n 1)"
  if [ -n "$JDK17" ]; then
    export JAVA_HOME="$JDK17"
  fi
fi

echo "==> 1/2 运行多模块全量单元测试 (:core-calc:test + :core-export:testDebugUnitTest + :app:testDebugUnitTest)"
bash ./gradlew :core-calc:test :core-export:testDebugUnitTest :app:testDebugUnitTest --no-daemon --console=plain

echo "==> 2/2 打包独立测试版 APK (:app:assembleBeta)"
bash ./gradlew :app:assembleBeta --no-daemon --console=plain

echo "==> 构建完成，最新 beta 安装包："
ls -lh "$ROOT_DIR/apk_history/beta/"*.apk | tail -n 3
