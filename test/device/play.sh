#!/bin/sh
# The version of Google Play, next to that of GitHub on the same phone: ./build.sh && ./build.sh play && test/device/play.sh
# All that both share is tried with the version of GitHub. Here: it opens, it is another app, and nothing in it can install.
set -eu
cd "$(dirname "$0")/../.."
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }
P=app.lumbre.play
adb uninstall $P > /dev/null 2>&1 || true; adb uninstall app.lumbre > /dev/null 2>&1 || true
# Google makes what people get out of the bundle. So do we, with Google's own tool, which also complains if the bundle is wrong
T=build/bundletool.jar; V=1.18.1
curl -sSfL --retry 3 -o $T "https://github.com/google/bundletool/releases/download/$V/bundletool-all-$V.jar"
echo "675786493983787ffa11550bdb7c0715679a44e1643f3ff980a529e9c822595c  $T" | sha256sum --quiet -c # the tool only looks: nothing of it goes into Lumbre
java -jar $T validate --bundle Lumbre-play.aab > build/bundle.txt || { cat build/bundle.txt; exit 1; }
java -jar $T build-apks --mode=universal --bundle Lumbre-play.aab --output build/play.apks --ks lumbre.jks --ks-pass file:lumbre.pass --ks-key-alias lumbre
unzip -qo build/play.apks universal.apk -d build
adb install -r Lumbre.apk; adb install -r build/universal.apk
words() { adb shell uiautomator dump /sdcard/w.xml > /dev/null 2>&1 || true; adb shell cat /sdcard/w.xml 2> /dev/null; }
shows() { for i in $(seq 1 30); do words | grep -q "$1" && return 0; sleep 2; done; words | head -c 3000; adb logcat -d -b crash | tail -40; echo "FAILED: nothing says $1"; exit 1; }
adb logcat -c || true
adb shell am start -W -n $P/app.lumbre.MainActivity; shows "$(sed -n 's/.*name="light">\(.*\)<.*/\1/p' res/values/strings.xml)"
echo "ok it opens"
adb shell dumpsys package $P > build/play.txt
if grep -q REQUEST_INSTALL_PACKAGES build/play.txt; then echo "FAILED: it may install"; exit 1; fi
[ "$(adb shell pm list packages app.lumbre | grep -c .)" = 2 ] || { echo "FAILED: they are not both there"; exit 1; }
echo "ok both live on one phone"
adb shell am start -W -n app.lumbre/.MainActivity; sleep 3
adb shell pidof $P > /dev/null; adb shell pidof app.lumbre > /dev/null; echo "ok and at the same time"
if adb logcat -d -b crash | grep -q "Process: app.lumbre"; then adb logcat -d -b crash | tail -40; exit 1; fi
