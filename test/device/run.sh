#!/bin/sh
# Runs the functional tests on the phone or emulator that adb sees. Erases any Lumbre that is on it.
#   ./build.sh && test/device/run.sh [calls|audio|trails|day|roads|life]
#   calls: talking as on a telephone. audio: the walkie. trails: outings, the map and my shadow. day: what else a family does with it. roads: other servers, no coverage, new phones, several tribes. life: updates, restarts, leaving and coming back.
#   Nothing: all of it
set -eu
cd "$(dirname "$0")/../.."
test/device/build.sh .
O=build/device; PART=${1:-all}; rm -f $O/*.txt
LIFE="wakes-after-update says-when-closed wakes-after-kill wakes-after-restart stays-off survives-update sealed-files switch-off leave join is-it-really scan-photo used-qr removed come-back"
CALLS="calls"
AUDIO="talk sound listen talk-with-keys late-voice volume signs"
TRAILS="late-route outing waits-in-a-place mountain-guide my-shadow stop-sharing"
ROADS="server-move wifi-only no-coverage bluetooth-choice direct-wifi orders-from-other-apps rubbish not-confirmed new-phone remove several-tribes direct-expelled trip"
adb() { "$ANDROID_HOME/platform-tools/adb" "$@" < /dev/null; }

allow() { # what a person would allow when asked. Older phones do not know all of them
    for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS BLUETOOTH_SCAN BLUETOOTH_ADVERTISE BLUETOOTH_CONNECT NEARBY_WIFI_DEVICES ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do
        adb shell pm grant app.lumbre android.permission.$p > /dev/null 2>&1 || true
    done
    adb shell appops set app.lumbre REQUEST_INSTALL_PACKAGES allow || true # before it starts: Android closes the app when this changes
}
phase() {
    echo "== $1"
    # Keep the last test messages on the runner even if the device disconnects.
    "$ANDROID_HOME/platform-tools/adb" logcat -T 1 '*:S' lumbretest:I AndroidRuntime:E > "$O/$1.log" 2>&1 &
    logger=$!
    adb shell am instrument -w -r -e phase "$1" -e real "${REAL:-no}" app.lumbre.test/app.lumbre.DeviceTest > $O/$1.txt 2>&1 || true
    kill "$logger" 2>/dev/null || true
    wait "$logger" 2>/dev/null || true
    sed -n 's/^INSTRUMENTATION_STATUS: stream=//p; /shortMsg/p; /longMsg/p; /Process crashed/p' $O/$1.txt
    adb shell true || { tail -30 "$O/$1.log"; tail -5 $O/$1.txt; echo "the emulated phone has died:"; tail -40 emulator.log; free -m; exit 1; }
}
adb logcat -c || true
adb uninstall app.lumbre > /dev/null 2>&1 || true
adb install --no-incremental -r Lumbre.apk
adb install --no-incremental -r $O/LumbreTests.apk
allow
case $PART in
    life) phase seed;;
    all) phase light;;
    calls|audio|trails|day|roads) phase $PART;;
    *) echo "no such part: $PART"; exit 1;;
esac
if [ $PART = life ] || [ $PART = all ]; then
running() { adb shell dumpsys activity services app.lumbre | grep -q 'ServiceRecord.*app.lumbre/.Radio'; }
await() { # a slow phone may tell Lumbre late that there is a new version, or that it has been restarted
    sleep "$1"
    running && return
    for elapsed in $(seq $(($1 + 5)) 5 90); do
        sleep 5
        if running; then echo "Radio appeared after $elapsed seconds"; return; fi
    done
}
echo "== update"
adb shell am start -W -n app.lumbre/.MainActivity > /dev/null; sleep 3
adb shell input keyevent HOME; sleep 2
adb install --no-incremental -r Lumbre.apk
await 8
if running; then echo "ok wakes-after-update"; else echo "FAILED wakes-after-update"; fi | tee $O/update.txt
# Android closes an app when it needs the memory. Afterwards Lumbre listens again, or says that it cannot.
# Not right after it was on the screen: for some seconds Android still allows everything
closes() { adb shell input keyevent HOME; sleep 20; adb shell su 0 kill -9 $(adb shell pidof app.lumbre | tr -d '\r'); }
listens() { # a service that waits for its turn to begin again still looks as it was, so its process has to be there too
    [ -n "$(adb shell pidof app.lumbre | tr -d '\r')" ] && adb shell dumpsys activity services app.lumbre | grep -q 'isForeground=true'
}
says() { adb shell dumpsys notification --noredact | grep -A60 'pkg=app.lumbre.* id=15 ' | grep -q 'Messages are not arriving'; }
wait_for() { for i in $(seq 1 45); do "$@" && return; sleep 2; done; return 1; }
either() { listens || says; }
exempt() { # may it go on with the screen off? yes or no, and it has to be so
    if [ $1 = yes ]; then adb shell dumpsys deviceidle whitelist +app.lumbre; else adb shell dumpsys deviceidle whitelist -app.lumbre; fi > /dev/null
    if adb shell dumpsys deviceidle whitelist | grep -q ',app.lumbre,'; then [ $1 = yes ]; else [ $1 = no ]; fi
}
asks() { adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1; adb shell cat /sdcard/window.xml | grep -q 'With the screen off'; }
closed() {
    exempt no || { echo "FAILED says-when-closed: the permission is still there"; return; }
    closes; sleep 12
    wait_for either || { echo "FAILED says-when-closed"; return; }
    if listens; then
        adb logcat -d | grep -E 'FGS: .*app.lumbre|ForegroundServiceStartNotAllowed' | tail -4 | cut -c1-600 || true # since Android 12 it depends on more than we know. If it may not, see asks-after-closing
        echo "   it listens again"; echo "ok says-when-closed"; return
    fi
    echo "   it says that it cannot"
    adb logcat -d | grep -E 'FGS: .*app.lumbre|ForegroundServiceStartNotAllowed' | tail -4 | cut -c1-600 || true
    adb shell am start -W -n app.lumbre/.MainActivity > /dev/null
    wait_for listens && ! says || { echo "FAILED says-when-closed: opened, and it still says so"; return; }
    adb shell input keyevent BACK; sleep 2 # from the conversation to the fire
    wait_for asks || { echo "FAILED says-when-closed: it does not ask"; return; }
    adb shell input keyevent BACK; sleep 1
    echo "ok says-when-closed"
}
awake() {
    exempt yes || { echo "FAILED wakes-after-kill: no permission"; return; }
    adb shell am start -W -n app.lumbre/.MainActivity > /dev/null; sleep 4
    closes; sleep 12
    wait_for listens && ! says || { exempt no; echo "FAILED wakes-after-kill"; return; }
    exempt no || { echo "FAILED wakes-after-kill: the permission stays"; return; } # what comes next is for everybody, who does not have it
    echo "ok wakes-after-kill"
}
echo "== closed"
closed | tee -a $O/update.txt
awake | tee -a $O/update.txt
restart() { # the phone goes off and on again
    adb reboot; sleep 5
    adb wait-for-device
    for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
    adb shell input keyevent 82
    # sys.boot_completed can precede delivery of BOOT_COMPLETED to apps.
    await 25
}
echo "== restart"
restart
adb logcat -d -b system -b main -b crash | grep -E 'app.lumbre|BOOT_COMPLETED|[[:space:]]lumbre[[:space:]]*:' | tail -35 || true
if running; then echo "ok wakes-after-restart"; else echo "FAILED wakes-after-restart"; fi | tee $O/restart.txt
phase off
restart
if running; then echo "FAILED stays-off"; else echo "ok stays-off"; fi | tee -a $O/restart.txt
phase again
adb shell pm clear app.lumbre
allow
phase join
fi

cat $O/*.txt | sed 's/^INSTRUMENTATION_STATUS: stream=//' | sed -n 's/^ok \([a-z-]*\).*/\1/p' | sort > $O/passed
sed -n 's/^| `\([a-z-]*\)` .*/\1/p' test/FEATURES.md | grep -vE '^(scanner|install-.*)$' | sort > $O/all # those are for scan.sh and upgrade.sh
printf '%s\n' $LIFE | sort > $O/life
printf '%s\n' $ROADS | sort > $O/roads
printf '%s\n' $CALLS | sort > $O/calls
printf '%s\n' $AUDIO | sort > $O/audio
printf '%s\n' $TRAILS | sort > $O/trails
printf '%s\n' start-family alone-first invite-qr | sort > $O/first # each of these begins with them
case $PART in # a new feature belongs to "day" until somebody says otherwise, so none can be forgotten
    day) comm -23 $O/all $O/life > $O/wanted; for other in roads calls audio trails; do comm -23 $O/wanted $O/$other > $O/rest; mv $O/rest $O/wanted; done;;
    calls|audio|trails|roads) sort $O/$PART $O/first > $O/wanted;;
    life) cp $O/life $O/wanted; comm -12 $O/passed $O/life > $O/some; mv $O/some $O/passed;;
    *) cp $O/all $O/wanted;;
esac
if ! diff $O/wanted $O/passed; then # a feature without its test, or a test that did not pass
    echo "== what Android says"
    adb logcat -d -v brief '*:S' lumbre:V lumbretest:V AndroidRuntime:E | tail -120
    echo "== what fell, ours or Android's"
    adb logcat -d -v brief -b crash | tail -60
    exit 1
fi
echo "all $(wc -l < $O/wanted) features work"
