#!/bin/bash
ZIP=/tmp/armdl/arm64-v8a-35_r09.zip
SHA=16f5bceca236b2737008977c4aaf826e46a8de7d
DST=/opt/android-sdk/system-images/android-35/google_apis
PKG='system-images;android-35;google_apis;arm64-v8a'
NAME=pixel_35_arm

export ANDROID_SDK_ROOT=/opt/android-sdk
export ANDROID_HOME=/opt/android-sdk
export ANDROID_AVD_HOME=$HOME/.android/avd
SDK=/opt/android-sdk/cmdline-tools/latest/bin

echo == jiaoyan sha1 ==
GOT=$(sha1sum $ZIP | cut -d' ' -f1)
echo got=$GOT want=$SHA
[ "$GOT" = "$SHA" ] || { echo SHA_MISMATCH; exit 1; }

echo == jieya ==
mkdir -p $DST
cd $DST && unzip -q -o $ZIP
ls $DST/arm64-v8a | head -12

echo == jian AVD ==
$SDK/avdmanager delete avd -n $NAME 2>/dev/null
$SDK/avdmanager create avd -n $NAME -k $PKG -d pixel_5 --force
ls $HOME/.android/avd

echo == qidong ==
nohup /opt/android-sdk/emulator/emulator -avd $NAME \
  -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -accel off \
  -memory 4096 -cores 4 \
  > /tmp/emu_arm.log 2>&1 &
echo started pid $!

echo == dengdeng jihuo ==
A=/opt/android-sdk/platform-tools/adb
$A wait-for-device
for i in $(seq 1 160); do
  b=$($A -s emulator-5556 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  echo "  [$i] boot=$b"
  [ "$b" = "1" ] && break
  sleep 15
done
$A -s emulator-5556 shell getprop ro.product.cpu.abi
$A devices
