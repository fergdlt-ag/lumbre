#!/bin/sh
# Starts an emulated phone with the given Android (26, 30, 35...), from Google's own SDK, and waits until it is ready.
set -eu
cd "$(dirname "$0")/../.."
API=$1; KIND=${2:-default}
CAMERA=emulated # quick, but it only shows moving colours
# With "scan", the camera looks at a room with an invitation on the wall. That is slow, so only the scanner is tried there.
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"
ldconfig -p | grep -q libpulse.so.0 || { sudo apt-get update -qq; sudo apt-get install -y -qq libpulse0; } > /dev/null # the emulator wants it even without sound
T="$ANDROID_HOME/cmdline-tools/latest/bin"
"$ANDROID_HOME/platform-tools/adb" emu kill > /dev/null 2>&1 && sleep 8 || true # one at a time
IMAGE="system-images;android-$API;$KIND;x86_64"
yes 2> /dev/null | "$T/sdkmanager" --install emulator platform-tools "$IMAGE" > sdk.log 2>&1 || { tail -20 sdk.log; exit 1; }
"$ANDROID_HOME/emulator/emulator" -version | head -1
echo no | "$T/avdmanager" create avd --force --name test --package "$IMAGE" --device pixel > /dev/null
printf "hw.camera.back=$([ "${3:-}" = scan ] && echo virtualscene || echo emulated)\nhw.camera.front=emulated\nhw.ramSize=2560\nhw.keyboard=yes\ndisk.dataPartition.size=3G\n" >> "$ANDROID_AVD_HOME/test.avd/config.ini"
if [ "${3:-}" = scan ]; then
    CAMERA=virtualscene
    P=$(mktemp -d) # an invitation on the wall, right in front of the camera
    BUILT=build/classes:build/kotlin/kotlinc/lib/kotlin-stdlib.jar
    javac -encoding UTF-8 -cp "$BUILT" -d "$P" test/device/Poster.java
    W="$ANDROID_HOME/emulator/resources"
    java -cp "$P:$BUILT" app.lumbre.Poster "$P/lumbre.png"; cp "$P/lumbre.png" "$W/"
    printf 'poster lumbre\nsize 1 1\nposition 0 0 -1.8\nrotation 0 0 0\ndefault lumbre.png\n' >> "$W/Toren1BD.posters"
fi
# The Android 16 host renderer can lose the display buffer during screen capture.
# Draw inside Android for the instrumented family tests. The virtual scene uses the host GPU.
GPU=swiftshader_indirect
case "$API-${3:-}" in
    36-scan|36-play|36-upgrade) ;;
    36-*) GPU=off;;
esac
nohup "$ANDROID_HOME/emulator/emulator" -avd test -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics \
    -gpu "$GPU" -camera-back $CAMERA -camera-front emulated > emulator.log 2>&1 &
adb() { timeout 20 "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }
started=$(date +%s)
until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; do
    [ $(($(date +%s) - started)) -lt 300 ] || { tail -30 emulator.log; exit 1; }
    sleep 2
done
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell settings put global hide_error_dialogs 1 # the launcher of a slow machine must not cover Lumbre. If Lumbre itself fails, its tests stop
adb shell input keyevent 82
sleep 10
echo "Android $(adb shell getprop ro.build.version.release) is ready after $(($(date +%s) - started)) s"
