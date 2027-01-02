# Lumbre

A walkie-talkie and message exchange for one family. Everyone sits around the same fire.
No accounts, no phone numbers, no ads, no cloud, and almost no libraries: that of its own language, Kotlin, and of Bouncy Castle the parts that agree on keys: ML-KEM, and TLS 1.3 for calls.

## Use it

1. Install the APK on each phone (Android 8 or newer).
2. On the first phone: **Start a new family**, a name, an animal. Then **Invite**.
3. On the next phone: **Scan my family's QR**, a name, an animal. Both phones have to be together, on the same
   Wi-Fi or with Bluetooth on both. The admin's phone shows numbers that the new phone shows too. The admin says yes, and that is all.
4. Hold the red button to talk. Let go when you finish. While you are listening, with Lumbre open, both volume keys held together do the same.
   If your phone uses those two keys for an accessibility shortcut (TalkBack, for example), that one comes first: it can be changed in Android's settings, under Accessibility.

**Walkie sounds.** Wait for the short burst of radio static before speaking. A slightly longer burst introduces an incoming voice while listening. The two soft notes still mark the end. The opening sounds are made on the phone and stay out of recordings, exports and manual replay.

**Bluetooth headset walkie (Android 12+).** Open your own active outing, then **Details > Headset walkie**. Check the names and enable it for this outing. Allow the microphone and the ongoing notification. A foreground microphone service lets the gesture work with the screen locked. Audio settings select the Bluetooth call device while talking. Enabling alone sends nothing.

First use **Test button** to check for automatic playback without opening the microphone. Disable autoplay on the headset. With a single Bluetooth call headset connected, wait five seconds after enabling, then use its play/pause gesture twice, one to three seconds apart. The first beep asks for confirmation. Wait for the ready tone, speak, then repeat the gesture to stop. Each turn lasts at most 15 seconds including connection time. The recipients are those of the outing, even if another chat is open. As with the red button, talking enables listening for replies.

Android chooses which app gets the key. Another player may take it, and other system media controls can send the same command. Use this only when ready to speak. Disable it from the map or the notification. Returning, stopping sharing, changing tribe, losing the headset or reaching the agreed return time ends the grant. It never survives a service restart.

**What Android asks for.** Notifications let you know when somebody writes, speaks or is late coming back. You can listen and write without a microphone. Lumbre asks for it when you try to speak, check the sound or use the camera for photos and videos with sound. Scanning a QR only needs the camera.
Bluetooth finds nearby phones or sensors. Before Android 12, Android calls that a location permission, and before Android 13 it does the same with direct Wi-Fi. An outing uses precise location to share your route with the people in the conversation, including with the screen off.
If messages arrive late, **More > Listen while the phone sleeps** lets you change how Android saves battery. This may cost more battery. **More > What Lumbre spends** says what it has done and how the battery went down: choose *Begin again* in the evening, and look in the morning. You can change permissions in the phone settings under Apps > Lumbre.

**At rest by default.** Lumbre stays silent and only tells you when somebody speaks or writes. Tap the small loudspeaker
to listen: you also hear what was said in the last two minutes. After ten quiet minutes it goes back to rest.

**Everybody, or only some.** Tap one or more animals, and only they will hear or read you. Tap nobody, and it is for the whole family.
Every message is born with its list of people, and that list never changes: whoever joins later does not see it.

**The pets show how you are doing.** Each animal starts small and grows with the days when you two are in touch. A message feeds it a little, a voice message more, and seeing each other
most. When it has been longer than is usual between you, a bowl appears above it. It never dies, shrinks or counts days in a row, and there is no notice. Each phone works it out by itself, from
the messages of the two of you and from the days on which the other phone was next to it, over Bluetooth or the same Wi-Fi. Of that it keeps only the day; nothing of this is ever sent.
Switch it off in **More > What the signs mean**, and those days are erased.

**Export.** **More > Export**, or hold somebody's face, puts a copy in a folder that you choose: *Conversations*, with a page for each that opens in any browser and the voices as `.m4a`, and
*Photos and videos*. You decide which conversations, and which of the two. In a folder that your cloud copies, your photos go there too. The next time, in the same folder, only what is new is added.
Lumbre needs no permission for it: Android gives it that folder and no other. Each time it asks for a fingerprint first (or the PIN, on a phone without one; with no lock at all nothing can be
exported), so that an unlocked phone in other hands is not enough. The copy is not sealed, and what is deleted in Lumbre stays in it.

**Photos and videos.** Tap the camera for a photo, hold it for a video of up to a minute, or choose one from the gallery
(videos up to 30 MB). You see it, and whom it is for, before it goes. Photos arrive by themselves; videos only over Wi-Fi, or when you tap them.
The place where they were taken, which phones like to write inside, is removed.

**Outings.** In a conversation, **+ > Outing**: where you are going, and when you will be back. A bubble shows the others the way you walk,
a point every five minutes, and when you were last seen. GPS needs no coverage: without it your phone remembers the way, and sends it at the next chance.
If you are half an hour late, *their* phones warn them, so it also works when yours has no battery. It ends when you say that you are back,
or twelve hours after the time you gave. The bubble says whose phone has answered that it can warn: with notifications off it cannot. Only the people of that conversation see it. Meanwhile a red bar on every screen, and the notification, say who sees you, with a **Stop sharing** button
that also deletes the way from their phones, in case it went to the wrong person.
Mark where you go, and where you end if it is another place, by tapping the map or writing its name. The topographic maps, and their names, are those of Spain, from the
[Instituto Geográfico Nacional](https://www.ign.es) (CC BY 4.0), and Switzerland, from [swisstopo](https://www.swisstopo.admin.ch), and the area of your outing is kept on the phone for when there is no coverage.
Their servers see which area you look at and the names you look for, but not who you are in Lumbre nor the way you walk. Elsewhere the way is drawn without a map.

**Leave it in a place.** Hold one of your own messages, a voice, words or a photo, and choose **Leave it in a place**: tap the map, and say how near one has to be (20, 50, 100 or 300 m).
Whoever it was for hears of it on getting there, while on an outing of their own, also without coverage; once in twelve hours, and never aloud by itself. Nobody is told who came by.
Next to one, the phone looks at where it is every 15 seconds instead of every five minutes, which costs battery. A recording that waits somewhere does not go away after a month.

**My shadow.** In **More**, or on the welcome screen without any tribe: write down a walk or a run, and race against yourself along the same way later. It waits until the satellites know where you are, then press **Start**, and put the phone in your pocket. The time is the total one: stops count too.
It is kept sealed **only on this phone**: no tribe, relay or map service hears of it, also if an outing is being shared at the same time. It stays when you leave a tribe, until you delete it. There is no copy: with the phone it is lost.
Open one and choose **Race against this**. Go to its start, press **Start**, and the clock begins when you cross the line, or after five seconds if you stand on it. In large letters it says how far ahead or behind you are, at the same point of the way; off the way or without satellites it says that, and no number. The shape shows you and your shadow, without a map. The finish comes by itself, also if the satellites say that you stand up to 20 metres before it: then both are compared at that place.

With **Tell me in my headphones** it also says it aloud: every kilometre, every 500 m on a short way, or every five minutes if you walk, and when one of you passes the other. Only in the headphones that were connected when you switched it on, which it remembers and names (a cable only until you pull it out), with a voice of Android that works without internet, and never over somebody who speaks on the walkie. It does not use the microphone. Android may hide part of the address of your headphones: then another pair with the same name could be taken for them.
There is no winner if the two are too close to call, or if part of the way was not seen and could have been a shortcut. It is for the same way in the same direction. Places are wrong by some metres, and so the seconds too: about six when running, and more on foot.
It looks at the satellites every two seconds, which costs battery: each recording shows how much of the whole phone went meanwhile. If Android stops it, Lumbre asks when you open it again whether to go on; what was missed is marked, and no line is drawn across it. Forgotten, it reminds you every three hours, and stops after twelve.

**Map for myself.** Open it from the welcome screen, **More** or **+**. Pick a point, search for a place or open a GPX without joining a family, granting location access or starting an outing. Nobody in the family receives the point. As above, map providers can see the area and searches. An outing already in progress keeps sharing until you stop it.

**Nearby names.** Move the map to the area or tap **Near me** before searching. Near me can use approximate location for one fix. Planning stops listening after a fix, when you leave or after 15 seconds. The names are ranked on the phone by match and distance to the map centre. Spain also uses the IGN gazetteer, so “cerro san pedro” finds “Cerro de San Pedro” near Colmenar Viejo. Search requests contain the words, not your GPS coordinates. Map tiles still reveal the area.

**A point for a Garmin watch.** Tap **Garmin** on either map while planning. If the destination and finish differ, choose one. Check the coordinates before leaving Lumbre.

- **Open Maps** gives Google Maps just that point. Check the pin in Maps, then [tap Share, choose Garmin Connect, select the device and sync](https://support.garmin.com/en-US/?faq=SVV3VeaxSL7nbaih1OOpG6). Check the destination on the watch. Connect rejected links sent directly by Lumbre.
- **Save GPX** lets you name the point. Save the GPX locally and choose **Open Explore**. If it does not open, [import the file from the Explore library](https://support.garmin.com/en-US/?faq=JB2oAqEgCU17c7IqE3yHvA).
[Sync the paired compatible watch](https://support.garmin.com/en-US/?faq=juwN9E3jlu5Io5IvAw5ac6) and check the saved location before navigating.
The file contains one waypoint. It is an independent copy outside Lumbre, including if Garmin syncs it to your account. Stopping an outing does not delete that copy.

**What is around you.** On an outing Lumbre says once when you come within some 400 metres of water, a hut, a pass or a peak. On the open map you are an arrow that turns with you,
with what you have in front of you lit up; below, the nearest water, hut and peak, how far and which way. Whoever of the tribe is also out, and lets you see it, appears with their animal.
The names come from the same two institutes (NGBE and swissNAMES3D), in squares of some 15 km, when you set off, and stay on the phone. A place on a map can be closed, or dry.

**The mountain from the side.** Add a route in a GPX file, from Wikiloc, a watch or a friend, and its profile stays over the conversation while the outing lasts:
how far they are, and how much is left to climb. A cross puts it away. The file is read on the phone; two hundred points of it travel to the others. **It is a help for the family, not a rescue service: call 112.**

**Memory.** Voice and videos are kept for a month, words and photos until the author deletes them. Long press your own message to request deletion for everyone. Older or modified apps and saved copies can keep it. A deletion marker stays for the life of the conversation because history has no expiry. Everything lives only on the phones of the people it was for.
A phone that was off gets what it missed later, from any relative who has it.

**Light on the battery.** Without coverage, the phone does not try: it waits for Android to say that there is a network.
What cannot be fetched is asked for again after 1 minute, 10 minutes, an hour, and then every 6 hours, and only when a relative is near.
Meanwhile a yellow button says how many messages are missing, and lets you try again yourself.

**A new or lost phone.** You belong to the family, not to your phone. An admin taps **More > Family > your name > New phone**
and shows you a QR. You are yourself again, with your name, your animal and your conversations, and the old phone falls silent.
What you shared with the admin comes back at once. What you shared with each of the others comes back when you meet them: their phone asks "is it really her?", and they tap yes.
Have two admins, so that one can help the other.

**Only together.** A voice or a face on a call can be forged. So nobody comes into the family, or gets a conversation back, from far away:
the two phones have to be next to each other, over Bluetooth or on the same Wi-Fi. There is nothing to learn, to keep or to give away.
If your phone is stolen on a trip, you are back when you see an admin.

**Several tribes.** **More > Another tribe**: friends, the football team, a trip. Each one is separate, with its own people, messages, keys and admins,
and in one of them nothing says that you are in another. They appear as a row of faces over the fire: tap one to be there. You hear the tribe where you are;
hold its face to hear it always, or never. The others wait with a number, and with a notice when Lumbre is not on the screen. A new one starts at rest.
Bring two fingers together, or tap the mountain, to see them all on a map. If you want, those where you talk more are a little bigger: that is off until you
turn it on, it is counted from then on and only on your phone, and turning it off erases it.
**For a trip or a party** you can light a tribe where somebody far away can come in too: they get a screenshot of the QR, good for one person and an hour, and you say yes
to each one. A family is never like that: this is decided when the tribe begins, and nobody can change it afterwards.

**Plans and shared costs.** Every conversation has a drawer, half hidden at the right edge: pull it to the middle, or tap it. In it are tasks,
each with a person, a day and a price if you like; a calendar with events and with the tasks that have a day; and who pays whom, with as few payments as possible and exact to the cent.
The drawer at the fire shows everything: the tasks and the calendar of all your tribes and people together. The same event in several places is one line, only on your phone.
Each place has its name and its colour next to what stands in it. Tap a tribe for all that is yours there, also what you share with each person, or a person for only that.
Before you write, it says who will see it. Whoever wrote something can show it to those who joined later.
The shopping list takes several things at once (`2 milk, bread, 1 kg tomatoes`), puts them in the order of the shop, and remembers: it suggests what you buy and,
once it has seen something bought three times, tells when it must be running out. Also from the conversation: `bring: milk, bread` or `/bring [milk, bread]` (or `buy`, `compra`); the word lights up, and the message goes to the list.
That memory is shared by the people of the conversation and never leaves their phones.
Say who each cost is for. Some can pay together, like a parent with three children among friends, as one or each counting. Only the people of that conversation see it,
everybody can change it, also without coverage, and in the end it is the same on every phone. Whoever joins later sees neither the earlier tasks nor the earlier costs.
Nothing of it is deleted because its day is over. And nothing stays lost: once a day two phones that hear each other compare in one envelope what both should have, and say again
what is missing, also what a third person wrote, if they are not there. It then says from whom it was recovered, until it comes from whoever wrote it.

**Plugins.** In the menu of a tribe. Things at home that say how they are: off until somebody turns them on, for one tribe and on one phone, the one that stays near the thing.
It reads it and tells the others, sealed like everything else; there is no account, no cloud and no history. A plugin is given neither messages, nor keys, nor who is in the tribe.
The first one reads the air sensors of Airthings over Bluetooth and says when there is too much radon. Plugins that need no library are part of Lumbre;
one that needs a library would be an app of its own, so that Lumbre never depends on it.

### Without internet

- **Bluetooth.** When there is no coverage, Lumbre asks whether to look for the family over Bluetooth: always, or only this time.
  Say "always" once on every phone, and nobody has to remember anything again: it goes on when it is needed and off when it is not
  (**More > How we reach each other** changes it). Android 10 or newer, best on 12 or newer.
  Voice and messages hop from phone to phone, roughly 10 to 30 metres per hop, less through walls. In airplane mode, switch
  Bluetooth back on, and follow the crew's instructions. A phone that still has internet becomes the bridge for the others: it takes
  a short look around when somebody is missing: when you open Lumbre, when a message is not answered, and otherwise once an hour, to spare the battery.
- **The same Wi-Fi**, even without internet: by itself, with nothing to choose.
- **Direct Wi-Fi** (Android 10 or newer): **More > How we reach each other > Direct Wi-Fi always on**, on every phone. One phone opens a
  network for the others, without a router, and nobody has to choose or accept anything on it: its name and password come from the key of
  the tribe and change every day. The phones take turns of 20 seconds to open it and to look for it,
  one turn for each person of the tribe, so two of them can take a minute until they are linked, and in a tribe of twelve up to four.
  Out of reach they look again every three minutes (a tribe of nine or more does not rest), and at once when you open Lumbre or send something.
  Two groups that have each linked on their own do not join when they meet. To try again, choose another way and then direct Wi-Fi once more. Which phones link then is not certain.
  It should reach farther than Bluetooth, and it spends more. **How far, and how much, is not measured yet.** No app may switch the Wi-Fi on: Lumbre shows you where.
- **Hotspot**: turn on one phone's hotspot and join it from the others. That is Wi-Fi without internet, too.

**Get ready beforehand:** let everybody join while all is well, choose "always" when Lumbre asks about Bluetooth, and try it once.
Lumbre does not replace emergency services or a real radio.

## Build it

There are two versions of the same app. People with one can talk to people with the other, and both can be on one phone.

| | GitHub | Google Play |
|---|---|---|
| For | Our own families | Everybody else |
| Name on the phone | Lumbre GitHub | Lumbre |
| Identity | `app.lumbre` | `app.lumbre.play` |
| Signed by | Our own key | A key that Google makes and keeps |
| Updates | An admin approves each one, and Lumbre installs it | Google Play. There is nothing in the app that can install |
| Only its own | `github/` | `play/` |
| Build | `./build.sh` | `./build.sh play` |
| Workflow | **Lumbre for GitHub**, with each push to `main` | **Lumbre for Google Play**, by hand, from a version that GitHub has published |

**More** says at the end which one it is. All the rest, `src/` and `res/`, is shared.

On GitHub: every push to `main` builds the first one. Download the APK from **Releases**.
On a computer with a JDK and the Android SDK: `ANDROID_HOME=/path/to/sdk ./build.sh`

The first build creates your signing key: `lumbre.jks` and `lumbre.pass`. Keep both private and safe.
Android only accepts an update signed with the same key. When the secrets `ANDROID_SIGNING_KEY_BASE64` (the file in base64)
and `ANDROID_SIGNING_KEY_PASSWORD` hold that key, GitHub publishes a normal release, and updates install over the old version.
Without them it publishes only a *test* version, signed with a throwaway key.

The version of Google Play has another key, the *upload key*. It only tells Google who sends the file; if it is lost, Google accepts a new one.
Make it once, on your own computer, and never use the key of GitHub for it:
`keytool -genkeypair -keystore play.jks -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 20000 -dname CN=Lumbre`
Then create the environment `play` in the settings of the repository, with yourself as required reviewer, and put there `PLAY_UPLOAD_KEY_BASE64`
(the file in base64) and `PLAY_UPLOAD_KEY_PASSWORD`. The workflow leaves `Lumbre-play.aab` in a pre-release called `play-1.N`, to upload by hand.

## How it is protected

| Part | Choice |
|---|---|
| Every message | Sealed separately for each person on its list, with a key that only those two phones know |
| Those keys | Agreed with ML-KEM-1024 (NIST FIPS 203), the strongest standard against quantum computers, with the code of Bouncy Castle. Our own of before has to give the same before every version. No elliptic curves |
| Voice | Travels once, under its own AES-256 key. That key goes in the sealed envelopes |
| Calls (a trial, switched off at first) | New keys for each call, thrown away at its end: TLS 1.3 with ML-KEM-1024 and the key that the two phones have already. Nobody else has reviewed this yet. Those who write TLS advise ML-KEM together with an elliptic curve, in case ML-KEM has a flaw; here the key of the two phones is the second lock |
| Photos and videos | Like voice, under their own key. Nobody is sent one without asking: each phone on the list fetches it from another one |
| Around it all | A family key that moves forward every day and cannot be turned back, and is replaced whenever a phone is removed or changed. AES-256-GCM |
| The QR | Holds only a key for the door, not the family's. Works once and for ten minutes. An old photo of it opens nothing, and nobody who scans it comes in, or gets a history back, until the admin says it is them, with both phones side by side |
| Receipts | Only the phone that opened an envelope can prove that it arrived |
| Who is who | Only admins decide, and every phone checks it for itself |
| Traffic analysis | All packets have the same size, except pieces of photos and videos. The voice codec has a constant rate. The meeting point changes daily. A call sends the same amount at the same pace, whether somebody speaks or not |
| On the phone | Files are sealed with a key locked by Android Keystore. Backups are off |

What it does **not** protect against:

- **An unlocked phone.** Whoever holds it can read everything on it. An admin can cut it off, but not erase it from afar.
- **A cheat inside your home's Wi-Fi** counts as near, and so would somebody far away with the help of a tampered phone next to you: look at the person, and at the numbers. An admin who still has version 1.25 or older lets people in
  from far away.
- **A dishonest admin.** They decide who comes in, but not who somebody is: that is for each of you to say. If they give somebody's place to another phone,
  that phone hears what is said to everybody. But everybody else sees "Clara?" until they say themselves that it is her, and until then it gets nothing private, old or new.
  The same goes for somebody new with the name of another. You can only say yes with that phone next to yours: look at who holds it. (A phone with version 1.28 or older still sends it new private messages.)
- **A relative returning your history** could, with a modified app, alter what others said in it. So what somebody else hands back says
  "Not confirmed yet" until the author's own phone confirms it, or puts it right. If the author has left, or has lost those messages, it stays so.
  Your own old words cannot be confirmed by anybody. Only a phone that got its identity back accepts a history, only from a phone next to it,
  only from conversations that relative was in, and only what was said before the return.
- **A dishonest relative** has the family key, so they can disturb: change the name others see, or flood the family with packets. Remove them, and the key changes.
  A recording, photo or video belongs to the first message that names it: nobody can claim, or delete, another person's.
  They could slip false pieces into a recording they can hear, and you may hear those live. But the author's phone tells each listener, in an
  envelope, the fingerprint of the whole: false pieces are thrown away and the true ones come.
- **Stolen keys keep working** until that phone is replaced or removed: the private keys between two phones do not renew themselves yet.
- **Somebody close by who wants to disturb.** Anybody can connect over Bluetooth, though they understand nothing and nothing of theirs opens.
  Whoever does not prove to have the family's key is cut off within half a minute, and strangers never get more than half of the places. Jamming the radio always works.
- **Who talks to whom.** Family phones carry envelopes they cannot open, but see whom they are for. The relay sees internet
  addresses and times, never voices, words or names. It can also see that a call is going on, and for how long. The two who talk learn each other's internet address.
- **A family whose phones are all lost.** There is no copy anywhere else.

This code has not been audited by an outside expert. The building blocks are standard, but the way they fit together is ours.
Two older kinds of cryptography remain around the app, not in it: ordinary TLS to the relay, as an extra wrapping,
and the RSA-4096 signature with which Android checks updates.

## Updates that survive a break-in

This is about the version of GitHub; the other one is updated by Google Play. For an admin it is one button, **More > Update the tribe**: first on this phone, and when Lumbre opens again, for everybody. It also shows who still has
an older version. The others are offered it when they open Lumbre, or by a notification.

GitHub stores the files, but it decides nothing. The admins do.

1. **Notice.** Once a day an admin's phone lists every new commit. One that is unsigned, or by an unknown account, gets a warning,
   and installing stays blocked until the admin says it is ours.
2. **Try.** The admin installs the new version first, after comparing its code with the one given outside GitHub.
3. **Approve.** Each member receives the SHA-256 of the exact file in a sealed envelope.
4. **Update.** The others install it only if every byte matches. Android also checks the signature, and older versions are refused.

Whoever has the version of Google Play trusts Google with this: no admin approves what it installs.

So somebody who takes over the GitHub account, or even the signing key, still cannot reach the family's phones through an update.
It does not help if an admin approves a bad version, or if somebody installs an APK received some other way.
An approval counts only while whoever made it is an admin: once they are not, their choice goes with them, and that of the other admins counts.

## The relay

Phones cannot normally reach each other directly over mobile networks, so an MQTT server passes the sealed packets along.
It is a pipe, not a cloud: packets are sent as "deliver now or drop", and Lumbre never asks it to store anything.
The default, `broker.hivemq.com`, is a free public **test** server with no promise of staying up. For everyday use, run your own
(Mosquitto on any small server, with TLS) and enter it under **Use my own relay** when starting the family.

**Moving to another server.** An admin enters it in **More > Family > Move to another server**, and that is all that anybody has to do.
Lumbre first checks that it answers. Every phone then listens in both places until all have moved, also one that was off for weeks or
has an older version. Afterwards the old server stays as a spare, for a day when the new one does not answer.
If a later version of Lumbre proposes another server than `broker.hivemq.com`, families who never chose their own follow by themselves.
An address of your own, such as `relay.example.org`, is best: then the machine behind it can change and no phone notices.

## Supply chain

- **In the app:** only two things from third parties, and of both only the parts that the code uses: the Kotlin library, and of Bouncy Castle ML-KEM and SHA-3, and TLS 1.3 for the keys of a call.
  Their licences are in the app, under `assets/`. The QR reader, the MQTT client and the drawings are all here.
- **Bouncy Castle:** 380 files of its source, unchanged, and one of ours in the place of theirs. [Why, how it is watched, and what was measured](vendor/bouncycastle/README.md). CI compares them every day with the commit that we name. It never updates itself:
  every day `vendor/watch.py` asks for security bulletins and tells them in a ticket, and then somebody looks. Only `Kem` and `CallKeys` may use it. What else it knows about encryption is not there, and no elliptic curve.
- **To build:** only a JDK, Google's Android SDK and the Kotlin compiler. `kotlin.sh` takes that from the releases of JetBrains,
  always the same version with the same SHA-256. No Gradle, no plugins, no GitHub actions by others.
- **Before signing:** everything has to pass for that very commit, whoever asks for the version: all the tests, on Android 8, 11 and 16, and the look at Bouncy Castle. `test/gate.py` makes sure that no workflow goes around it.
- **To sign:** a second machine that has compiled nothing. It gets the finished file, checks its hash, its name, its version and its permissions, and only then sees the key.
  That protects the key. It would not notice a compiler that puts something into the app: against that there is only its fixed hash.
- `build.sh` stops if a file differs from `SHA256SUMS` or is not in it, if anything but Android, Java and Kotlin is imported, except by `Kem` and `CallKeys`,
  if the code could load other code, or if the APK asks for a permission that the manifest does not list.
- Every pull request is tested: `test.sh` checks the encryption, compares ML-KEM with Java's and with our own of before, and simulates a whole family;
  then each feature is used on emulated phones with Android 8, 11 and 16. See [what is tested](test/FEATURES.md).

After changing the code on purpose, refresh the list:
`sh sums.sh new`

## Where things are

`Hearth` all the decisions · `Tapes` what is said, `Album` photos and videos, `Past` a history given back, `Door` coming in, and `Patience` when to ask again for them · `Tribe` who is who · `Item` and `Story` messages · `Voices` recordings, photos and videos · `Note` and `Mail` envelopes ·
`Peers` and `Kem` keys between two phones, `OwnKem` in `test/core` our own ML-KEM of before · `Keys` the family key · `Disk` and `Vault` storage · `Packet`, `Gate` the air ·
`Camp` one tribe on this phone · `Relay`, `Relays` internet · `Server` which one · `Lan` Wi-Fi · `Direct` Wi-Fi from phone to phone · `Blue` Bluetooth · `Nearby` both, `Reach` when, `Seeker` how hard · `Meter`, `Spent` what it costs · `Voice`, `Ear` sound · `Calls` who rings and when a microphone may be open, `CallKeys` with which keys, `Wire` and `Heard` how the sound travels, `Switchboard` all of it together, `Phone`, `CallSound`, `CallPages` on Android (a trial, switched off at first) · `Radio` background service, `Notices` what it says outside the screen · `Qr`, `ScanView` codes · `CameraView`, `Pictures` photos and videos ·
`Effort`, `Efforts`, `Course`, `Race`, `Cues`, `Teller`, `Tracker`, `TrackView`, `ShadowPages` my shadow · `Pin`, `Pins`, `PinPages` messages that wait in a place · `Plugin`, `Airthings`, `Airwave`, `Thing`, `Things`, `PluginPages` things at home · `Task`, `Tasks`, `Agenda`, `Shop`, `Costs`, `PlanPages`, `ShopTab`, `DaysTab`, `MoneyTab`, `Paper`, `Forms`, `Place` the drawer · `Part`, `Outings`, `Route`, `Plan`, `Globe` outings · `Spot`, `Spots` what is around · `OutingPages`, `Planning`, `OpenOuting`, `Locator`, `RedBar`, `BudsButton`, `Guide`, `MapView`, `ProfileView`, `Tiles` their screens · `MainActivity`, `Screen`, `Pages`, `Menu` the window and what every screen is made of · `FirePages`, `ChatPages`, `PhotoPages`, `PeoplePages`, `TribePages`, `JoinPages`, `MorePages`, `Volume`, `Talk` screens · `FireView`, `TribeMap`, `Face`, `RoundButton`, `Animal`, `Symbol`, `Bond`, `Days` what is drawn on them · `Download` the web · `Updates`, `Update` in `github/`, `Approval` updates · `Boot` start

## Licence

**All rights reserved. The licence has not been decided yet.** The code is public so that anybody can read it and check it.
Until there is a licence, please do not reuse, modify or redistribute it. For the same reason, code from other people cannot be accepted yet;
ideas and reports of faults are welcome as tickets.
