# Lumbre

A walkie-talkie and message exchange for one family. Everyone sits around the same fire.
No accounts, no phone numbers, no ads, no libraries, no cloud. About 4,400 lines of Java.

## Use it

1. Install `Lumbre.apk` on each phone (Android 8 or newer). Pick an animal and a name.
2. On the first phone, tap **Light a new fire**, then **Invite**.
3. On the next phone, tap **Join a fire by QR** and scan. One scan connects both.
4. Hold the red button to talk. Let go when you finish.

**At rest by default.** Lumbre stays silent and only tells you when somebody speaks or writes. Tap the small loudspeaker
to listen: you also hear what was said in the last two minutes. After ten quiet minutes it goes back to rest.
It starts by itself after the phone restarts or the app is updated.

**Private.** Tap somebody's animal to talk or write to that person alone. The rest of the family cannot open it.
The first time, both phones need to be reachable for a moment to swap keys.

Asleep animals are phones that have not been heard from in 30 minutes.
**Replay** repeats the last voice message, which is kept in memory only.

### Messages

Tap **Messages** to write, or use the one-tap answers: *I'm OK*, *Where are you?*, *I need help*.
Messages live only on the family's phones, for 30 days. When two phones meet, each gives the other what it missed
in the last 7 days, including messages by somebody else. So a message can reach a phone that was off, carried by any
relative who has it. Under each message you see whom it has reached.

### Without internet

- **Bluetooth mode** (**More > Turn on Bluetooth mode**, on every phone; Android 10 or newer, best on 12 or newer).
  Voice and messages go straight from phone to phone, and hop across phones in between. Expect roughly 10 to 30 metres
  per hop, less through walls. In airplane mode, switch Bluetooth back on, and follow the crew's instructions.
  If one phone still has internet, it becomes the bridge for the others.
- **Hotspot**: turn on one phone's hotspot and join it from the others. It reaches further than Bluetooth, and works
  while the app is open on the screen.

**Get ready beforehand:** install the app and scan the QR on every phone while all is well, then try Bluetooth mode once.
Lumbre does not replace emergency services or a real radio.

## Build it

On GitHub: every push to `main` builds the app. Download the APK from **Releases**.
To build again by hand, open **Actions > Build Lumbre > Run workflow**.

On a computer with a JDK and the Android SDK: `ANDROID_HOME=/path/to/sdk ./build.sh`

The first build creates your signing key: `lumbre.jks` and `lumbre.pass`. Keep both private and safe.
Android only accepts an update signed with the same key. When the secrets `KEYSTORE_B64` (the file in base64)
and `KEYSTORE_PASS` hold that key, GitHub publishes a normal release, and updates install over the old version:
nobody rescans, and messages stay. Without them it publishes only a *test* version, signed with a throwaway key.

## How it is protected

| Part | Choice |
|---|---|
| Private conversations | A separate key for every two people, agreed with ML-KEM-1024 (NIST FIPS 203), inside the family encryption. No elliptic curves |
| Sharing the key | 256 random bits, by QR, in person. It never crosses a network |
| Encryption | AES-256-GCM, with a new key for every press of the button |
| Quantum computers | The family key involves no public-key step at all. AES-256 and HMAC-SHA256 with 256-bit keys are considered quantum resistant |
| Older conversations | The key moves forward daily, one way, and old ones are erased. Network traffic recorded before yesterday stays closed even to someone who takes a phone today |
| Replays and tampering | Every packet is authenticated, dated and accepted once |
| Traffic analysis | All packets have the same size. The codec has a constant rate. The meeting point changes daily |
| On the phone | The key and the messages are locked by Android Keystore. Backups are off, and the QR screen blocks screenshots |

What it does **not** protect against:

- **A photo of the QR.** It is the key: whoever has it can listen from that day on.
- **An unlocked phone.** Whoever holds it can read the last 30 days of messages.
- **A newcomer reading recent messages.** Someone who joins receives the last 7 days of written messages.
- **Removing one person.** Everyone shares one key. To remove somebody, light a new fire and rescan.
- **Pretending inside the family, in the common channel.** A member with a modified app could use another member's name there. In private conversations this does not work: compare the numbers under *Only the two of you* once, in person.
- **Who writes to whom.** Family phones carry private messages they cannot open, but they can see whom they are for.
- **Old private messages, if a phone and its family key are both taken.** Private keys do not change daily.
- **Someone knowing that you talk.** The relay sees internet addresses and times, never voices or names.
- **Missed voice.** Voice is live only. If a phone is off or out of range, it does not hear you. Write instead.

This code has not been audited by an outside expert. ML-KEM is written here from the standard, and every build compares
it with Java's own version. If it had a flaw, private messages would still be sealed against anyone outside the family.

Two older kinds of cryptography remain around the app, not in it: the connection to the relay uses ordinary TLS, as an extra
wrapping around packets that are already sealed, and Android itself checks app updates with an RSA-4096 signature.

## Updates that survive a break-in

GitHub stores the files, but it decides nothing. The phone that lit the fire is the *guardian*; the QR tells every phone who that is.

1. **Notice.** Once a day the guardian's phone lists every new commit. One that is unsigned, or by an unknown account, gets a warning,
   and installing stays blocked until the guardian says it is ours.
2. **Try.** The guardian installs the new version first, after comparing its code with the one given outside GitHub.
3. **Approve.** The guardian's phone sends each member the SHA-256 of the exact file, as a private message under their own key.
4. **Update.** The others download it from GitHub and install it only if every byte matches. Android also checks the signature,
   and older versions are refused.

So somebody who takes over the GitHub account, or even the signing key, still cannot reach the family's phones through an update.
It does not help if the guardian approves a bad version, if the guardian's phone itself is taken over, or if somebody installs
an APK received some other way. A commit made from inside your own GitHub account looks legitimate: that is why every change is shown.
If the guardian's phone is lost, light a new fire. Keep the signing key in the `release` environment with a required reviewer.

## The relay

Phones cannot normally reach each other directly over mobile networks, so an MQTT server passes the sealed packets along.
It is a pipe, not a cloud: packets are sent as "deliver now or drop", and Lumbre never asks it to store anything.
The default, `broker.hivemq.com`, is a free public **test** server with no promise of staying up.
For everyday use, run your own (Mosquitto on any small server, with TLS) and enter it under
**Use my own relay** before lighting the fire. The QR carries it to everyone.

## Supply chain

- **In the app:** nothing from third parties. The QR code reader, the MQTT client and the drawings are all here.
- **To build:** only a JDK and Google's Android SDK. No Gradle, no plugins, no downloads, no GitHub actions by others.
- `build.sh` stops if a file differs from `SHA256SUMS`, if anything but Android and Java is imported,
  if the code could load other code, or if the APK asks for a permission that the manifest does not list.
- `test.sh` checks encryption, networking and QR on any computer with a JDK.

After changing the code on purpose, refresh the list:
`find src res AndroidManifest.xml -type f | sort | xargs sha256sum > SHA256SUMS`

## Where things are

`Keys` family encryption · `Peers` and `Kem` private conversations · `Packet` what is sent · `Gate` no repeats · `Relay` internet · `Lan` Wi-Fi · `Blue` Bluetooth · `Note` and `Notes` messages · `Ear` ordering ·
`Voice` sound · `Radio` background service · `Vault` key storage · `Qr` codes · `ScanView` camera ·
`FireView`, `RoundButton` and `Animal` drawing · `Boot` start · `Update` and `Approval` updates · `MainActivity` screens
