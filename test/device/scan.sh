#!/bin/sh
# Reads a real QR with the camera. After "emulator.sh API KIND scan", and with the tests already built by run.sh.
set -eu
cd "$(dirname "$0")/../.."
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }
adb uninstall app.lumbre > /dev/null 2>&1 || true
adb install -r Lumbre.apk; adb install -r build/device/LumbreTests.apk
for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS; do adb shell pm grant app.lumbre android.permission.$p > /dev/null 2>&1 || true; done
adb shell am instrument -w -r -e phase scan app.lumbre.test/app.lumbre.DeviceTest | tee build/scan.txt | sed -n 's/^INSTRUMENTATION_STATUS: stream=//p; /^ .*|$/p; /Msg/p'
grep -q 'stream=ok scanner' build/scan.txt || { adb logcat -d -v brief '*:S' lumbre:V AndroidRuntime:E | tail -40; exit 1; }
