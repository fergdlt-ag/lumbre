#!/bin/sh
# Comes from the last published version: its own tests start a family with it, and then this version takes over.
#   ./build.sh && test/device/upgrade.sh
set -eu
cd "$(dirname "$0")/../.."
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }
mv Lumbre.apk this.apk; VERSION=2 sh build.sh > next.log 2>&1 || { cat next.log; exit 1; } # one more, to see this version replace itself
mv Lumbre.apk next.apk; mv this.apk Lumbre.apk
LAST=$(git ls-remote --tags "https://github.com/${GITHUB_REPOSITORY:-fergdlt-ag/lumbre}" 'v1.*' | sed 's/.*refs.tags.//' | grep -v '\^' | sort -V | tail -1)
D=build/last; rm -rf $D; git init -q $D
git -C $D fetch -q --depth 1 "https://github.com/${GITHUB_REPOSITORY:-fergdlt-ag/lumbre}" "refs/tags/$LAST"
git -C $D checkout -q FETCH_HEAD
cp lumbre.jks lumbre.pass $D/ # the same signature, as in real life
(cd $D && sh build.sh > build.log 2>&1) || { cat $D/build.log; exit 1; }
test/device/build.sh $D; test/device/build.sh .
run() { adb shell am instrument -w -r -e phase "$1" app.lumbre.test/app.lumbre.DeviceTest | sed -n 's/^INSTRUMENTATION_STATUS: stream=//p'; }
before() {
  adb uninstall app.lumbre > /dev/null 2>&1 || true
  adb uninstall app.lumbre.test > /dev/null 2>&1 || true
  adb install -r $D/Lumbre.apk; adb install -r $D/build/device/LumbreTests.apk
  for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_ADVERTISE BLUETOOTH_CONNECT NEARBY_WIFI_DEVICES ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant app.lumbre android.permission.$p > /dev/null 2>&1 || true; done
  adb logcat -c || true
  echo "== a family with $LAST"; run seed | tee build/before.txt
  grep -q '^ok invite-qr' build/before.txt && ! grep -q '^FAILED' build/before.txt
}
# Only a family with its messages: everything else that the old version can do was tried when it was new.
# If it does not get that far, that says nothing about this one: we say why, and try once more.
before || { grep '^FAILED' build/before.txt || true; tail -5 build/before.txt; adb logcat -d -b crash | tail -40; before; }
adb install -r Lumbre.apk; adb install -r build/device/LumbreTests.apk
echo "== this version installs the next one, as people do"
adb push next.apk /data/local/tmp/next.apk; adb shell chmod 644 /data/local/tmp/next.apk
run allow | tee build/install.txt; run install | tee -a build/install.txt
now=$(adb shell dumpsys package app.lumbre | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1)
echo "installed: 1.$now"; test "$now" = 2 || { adb logcat -d | grep -i "PackageInstaller\|lumbre" | tail -40; exit 1; }
run installed | tee -a build/install.txt
grep -q '^ok install-done' build/install.txt && ! grep -q '^FAILED' build/install.txt
echo "== and has everything"; run again | tee build/upgrade.txt
grep -q '^ok survives-update' build/upgrade.txt && ! grep -q '^FAILED' build/upgrade.txt
