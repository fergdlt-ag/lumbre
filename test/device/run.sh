#!/bin/sh
# Runs the functional tests on the phone or emulator that adb sees. Erases any Lumbre that is on it.
#   ./build.sh && test/device/run.sh
set -eu
cd "$(dirname "$0")/../.."
newest() { ls -d "$ANDROID_HOME/$1"/$2 | grep -vE 'beta|rc|ext' | sort -V | tail -1; }
BT=$(newest build-tools '[0-9]*'); LIB=$(newest platforms 'android-[0-9]*')/android.jar
O=build/device; rm -rf $O; mkdir -p $O/classes
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }

javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -bootclasspath "$LIB:$BT/core-lambda-stubs.jar" \
    -cp build/classes -d $O/classes test/device/DeviceTest.java test/device/Pal.java test/core/Broker.java
"$BT/aapt2" link -I "$LIB" --manifest test/device/AndroidManifest.xml -o $O/tests.apk
find $O/classes -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api 26 --lib "$LIB" --classpath build/classes --output $O
(cd $O && zip -qX tests.apk classes.dex)
"$BT/zipalign" -f 4 $O/tests.apk $O/aligned.apk
"$BT/apksigner" sign --ks lumbre.jks --ks-pass file:lumbre.pass --out $O/LumbreTests.apk $O/aligned.apk

allow() { # what a person would allow when asked. Older phones do not know all of them
    for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_ADVERTISE BLUETOOTH_CONNECT ACCESS_FINE_LOCATION; do
        adb shell pm grant app.lumbre android.permission.$p > /dev/null 2>&1 || true
    done
}
phase() {
    echo "== $1"
    adb shell am instrument -w -r -e phase "$1" app.lumbre.test/app.lumbre.DeviceTest > $O/$1.txt 2>&1 || true
    sed -n 's/^INSTRUMENTATION_STATUS: stream=//p; /shortMsg/p; /longMsg/p; /Process crashed/p' $O/$1.txt
}
adb logcat -c || true
adb uninstall app.lumbre > /dev/null 2>&1 || true
adb install -r Lumbre.apk
adb install -r $O/LumbreTests.apk
allow
phase light
echo "== update"
adb shell am start -W -n app.lumbre/.MainActivity > /dev/null; sleep 3
adb shell input keyevent HOME; sleep 2
adb install -r Lumbre.apk
sleep 8
if adb shell dumpsys activity services app.lumbre | grep -q 'ServiceRecord.*app.lumbre/.Radio'; then echo "ok wakes-after-update"; else echo "FAILED wakes-after-update"; fi | tee $O/update.txt
phase again
adb shell pm clear app.lumbre
allow
phase join

cat $O/*.txt | sed 's/^INSTRUMENTATION_STATUS: stream=//' | sed -n 's/^ok \([a-z-]*\).*/\1/p' | sort > $O/passed
sed -n 's/^| `\([a-z-]*\)` .*/\1/p' test/FEATURES.md | grep -v '^scanner$' | sort > $O/wanted # that one is for scan.sh
if ! diff $O/wanted $O/passed; then # a feature without its test, or a test that did not pass
    echo "== what Android says"
    adb logcat -d -v brief '*:S' lumbre:V lumbretest:V AndroidRuntime:E | tail -120
    exit 1
fi
echo "all $(wc -l < $O/wanted) features work"
