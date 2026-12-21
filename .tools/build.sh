#!/usr/bin/env bash
# 编译 APK 并发布到远端电脑桌面。
#
#   bash .tools/build.sh              编译 + 发布（版本号没变时只传差分）
#   bash .tools/build.sh --install    编译 + 发布 + 从桌面装到手机
#   bash .tools/build.sh --full       编译 + 强制全量上传
#
# 远端桌面 D:/Desktop 始终保留一份完整的 APK，装机也从桌面那份取。
set -euo pipefail

ROOT=/home/guang/dev/拾痕
CONTAINER=project_shihen
WORK=/workspace/anchor-notes
cd "$ROOT"

VER=$(grep -oP 'versionName\s*=\s*"\K[^"]+' src/app/build.gradle.kts)
NAME="anchor-notes-${VER}-debug.apk"
TEST_NAME="anchor-notes-${VER}-debug-androidTest.apk"

echo "== 1/4 同步源码到构建容器 =="
docker cp src/app/src/main/. "$CONTAINER:$WORK/app/src/main/"
docker cp src/app/src/androidTest/. "$CONTAINER:$WORK/app/src/androidTest/"
# 构建脚本也要同步：改了依赖、编译选项不会自动进容器
docker cp src/app/build.gradle.kts "$CONTAINER:$WORK/app/build.gradle.kts"

echo "== 2/4 编译 =="
docker exec -w "$WORK" "$CONTAINER" bash -lc \
  './gradlew --no-daemon assembleDebug assembleDebugAndroidTest 2>&1 | grep -E "^e:|BUILD|FAIL|error:" | head -20'

echo "== 3/4 取包到 dist =="
mkdir -p dist
docker cp "$CONTAINER:$WORK/app/build/outputs/apk/debug/app-debug.apk" "dist/$NAME"
docker cp "$CONTAINER:$WORK/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "dist/$TEST_NAME"
ls -l "dist/$NAME" "dist/$TEST_NAME"

echo "== 4/4 发布到远端桌面 =="
python3 .tools/publish.py --apk "dist/$NAME" --name "$NAME" "$@"

echo "== 测试包同步到远端工作目录 =="
python3 - <<'PYEOF'
import sys, os
sys.path.insert(0, '.tools')
import publish
env = publish.env_with_password()
publish.upload('dist/' + [f for f in os.listdir('dist') if f.endswith('-androidTest.apk')][0],
               'D:/program/anchor-notes/app-debug-androidTest.apk', env, 300)
PYEOF

echo "== 完成 =="
