#!/bin/sh
# Tests the encryption, the decisions, the network code and the QR code on any computer with a JDK.
#   ./test.sh          everything once
#   ./test.sh 20       twenty times, each with other luck and at another hour
#   ./test.sh attacks  only what an attacker or bad luck could do
set -e
cd "$(dirname "$0")"
S=src/app/lumbre; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
javac -encoding UTF-8 -d "$O" $(for f in Chord Page Spot Bond Packet Approval Kem Peers Disk Tribe Note Mail Globe Plan Route Item Story Voices Costs Shop Task Part Days Tasks Agenda Thing Things Airwave Outings Hearth Keys Gate Roads Reach Server Guests Ear Relay Lan Qr; do echo $S/$f.java; done) test/core/*.java
case "${1:-1}" in
    attacks) java -ea ${SEED:+-Dseed=$SEED} -cp "$O" app.lumbre.CoreTest attacks ;;
    1) java -ea ${SEED:+-Dseed=$SEED} -cp "$O" app.lumbre.CoreTest ;;
    *) for i in $(seq 1 "$1"); do
        java -ea -cp "$O" app.lumbre.CoreTest > "$O/out" 2>&1 || { cat "$O/out"; exit 1; }
        echo "round $i: $(tail -1 "$O/out") ($(grep luck "$O/out"))"
    done ;;
esac
