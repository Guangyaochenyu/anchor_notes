#!/bin/bash
# 在 ARM 真机（远端 vivo V2301A，arm64-v8a / Android 16）上跑 instrumented 测试。
# 用法: bash .tools/arm_test.sh
#
# 流程: 同步代码 -> 容器编译 -> 传包到远端桌面 -> 真机安装 -> 真机跑测试。
# 注意: 这台手机是日常在用的设备，跑测试时别同时用手机；测试包里没图标，跑完不影响使用。
set -e
cd /home/guang/dev/拾痕
C=project_shihen

echo '== sync =='
docker cp src/app/src/main/. $C:/workspace/anchor-notes/app/src/main/
docker cp src/app/src/androidTest/. $C:/workspace/anchor-notes/app/src/androidTest/
docker exec $C bash -lc 'cd /workspace/anchor-notes/app/src/androidTest/java/com/anchornotes/app && mkdir -p /tmp/gone && mv -f DiagTest.kt WebPageShotTest.kt /tmp/gone/ 2>/dev/null; true'

echo '== build =='
docker exec -w /workspace/anchor-notes $C bash -lc 'export LANG=C.utf8 LC_ALL=C.utf8; ./gradlew --no-daemon assembleDebug assembleDebugAndroidTest 2>&1 | tail -3'

echo '== fetch =='
docker cp $C:/workspace/anchor-notes/app/build/outputs/apk/debug/app-debug.apk dist/anchor-notes-0.1.2-debug.apk
docker cp $C:/workspace/anchor-notes/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk dist/app-debug-androidTest.apk

echo '== upload =='
python3 -c "import sys; sys.path.insert(0,'.tools'); import publish; env=publish.env_with_password(); publish.upload('dist/anchor-notes-0.1.2-debug.apk','D:/program/anchor-notes/anchor-notes-0.1.2-debug.apk',env); publish.upload('dist/app-debug-androidTest.apk','D:/program/anchor-notes/app-debug-androidTest.apk',env)"

echo '== run on the arm64 phone =='
python3 -c "import sys; sys.path.insert(0,'.tools'); import publish; env=publish.env_with_password(); print(publish.run_ps1('remote_arm_run.ps1', [], env, 2500))"
