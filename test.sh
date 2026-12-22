#!/bin/sh
# Tests the encryption, the network code and the QR code on any computer with a JDK.
set -e
cd "$(dirname "$0")"
S=src/app/lumbre; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
javac -encoding UTF-8 -d "$O" $S/Packet.java $S/Approval.java $S/Kem.java $S/Peers.java $S/Note.java $S/Notes.java $S/Keys.java $S/Gate.java $S/Ear.java $S/Relay.java $S/Lan.java $S/Qr.java test/core/CoreTest.java
java -ea -cp "$O" app.lumbre.CoreTest
