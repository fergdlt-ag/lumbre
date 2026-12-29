#!/bin/sh
# Starts an emulated phone and runs one part of the tests on it: test/device/try.sh API KIND day|roads|life|scan|upgrade|play
# Now and then the emulator itself falls. That says nothing about Lumbre, so it gets one more chance, and only then.
set -eu
cd "$(dirname "$0")/../.."
once() {
    [ $3 = scan ] && test/device/build.sh .
    test/device/emulator.sh $1 $2 $3 || return 1
    case $3 in
        scan) test/device/scan.sh;;
        upgrade) test/device/upgrade.sh;;
        play) sh build.sh play; test/device/play.sh;;
        *) test/device/run.sh $3;;
    esac
}
if once "$@"; then exit 0; fi
if timeout 20 "$ANDROID_HOME/platform-tools/adb" shell true < /dev/null; then exit 1; fi # it is alive: the fault is ours
echo "== the emulated phone has fallen. Once more"
pkill -9 qemu-system || true; sleep 3
# If the Google APIs image went offline, run the same suite on stock Android at the same API level.
# A connected device with a failing test already stopped above.
if [ "$1" = 36 ] && [ "$2" = google_apis ]; then
    echo "== retrying $3 on Android 16 AOSP"
    set -- "$1" default "$3"
fi
once "$@"
