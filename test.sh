#!/bin/sh
# Tests the encryption, the network code and the QR code on any computer with a JDK.
set -e
cd "$(dirname "$0")"
S=src/app/lumbre; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
javac -encoding UTF-8 -d "$O" $(for f in Packet Approval Kem Peers Disk Tribe Note Mail Item Story Voices Hearth Keys Gate Ear Relay Lan Qr; do echo $S/$f.java; done) test/core/*.java
java -ea -cp "$O" app.lumbre.CoreTest
