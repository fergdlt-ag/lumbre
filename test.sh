#!/bin/sh
# Tests the encryption, the decisions, the network code and the QR code on any computer with a JDK. kotlin.sh fetches the Kotlin compiler.
#   ./test.sh          everything once
#   ./test.sh 20       twenty times, each with other luck and at another hour
#   ./test.sh attacks  only what an attacker or bad luck could do
set -e
cd "$(dirname "$0")"
sh sums.sh vendor
S=src/app/lumbre; O=$(mktemp -d)
T=$(mktemp -d); trap 'rm -rf "$O" "$T"' EXIT
K=$(sh kotlin.sh "$T/kotlin")
SRC="$(for f in Chord Page Spot Bond Packet Approval Kem Peers Disk Tribe Note Mail Globe Plan Route Item Story Voices Costs Shop Task Part Days Tasks Agenda Thing Things Pin Pins Effort Efforts Course Race Cues Calls Airwave Outings Hearth Keys Patience Album Tapes Past Door Gate Roads Reach Seeker Meter CallKeys Heard Wire Switchboard Server Guests Ear Relay Lan Qr; do echo $S/$f.*; done) $(echo test/core/*.kt test/core/*.java)"
mkdir "$T/vendor"; javac --release 8 -encoding UTF-8 -nowarn -Xlint:-options -d "$T/vendor" $(find vendor/bouncycastle/*/src/main/java -name '*.java')
"$K/bin/kotlinc" -no-reflect -jvm-target 1.8 -cp "$T/vendor" -d "$O" $SRC
javac -encoding UTF-8 -Xlint:-classfile -cp "$O:$K/lib/kotlin-stdlib.jar" -d "$O" $(echo $SRC | tr " " "\n" | grep "\.java$")
CP="$O:$T/vendor:$K/lib/kotlin-stdlib.jar"
case "${1:-1}" in
    attacks) java -ea ${SEED:+-Dseed=$SEED} -cp "$CP" app.lumbre.CoreTest attacks ;;
    1) java -ea ${SEED:+-Dseed=$SEED} -cp "$CP" app.lumbre.CoreTest ;;
    *) for i in $(seq 1 "$1"); do
        java -ea -cp "$CP" app.lumbre.CoreTest > "$O/out" 2>&1 || { cat "$O/out"; exit 1; }
        echo "round $i: $(tail -1 "$O/out") ($(grep luck "$O/out"))"
    done ;;
esac
