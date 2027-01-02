# What Lumbre does, and the test that proves it

Each line is one feature, used on an emulated phone the way a person would. The rest of the family are other phones
without a screen, running the same code over real sockets. **A pull request cannot pass if one of these tests fails or is missing.**
A new feature starts with a new line here.

| Test | Feature |
|---|---|
| `start-family` | Pick a point on the personal map offline before joining, then start a family: name, animal, own relay. All eight animals fit at 320, 360 and 412 dp |
| `alone-first` | Reopen at the fire while alone and access the personal map from More |
| `family-first` | Reopen with the family conversation in front |
| `chat-back` | Drawn arrow and system Back both return to the fire |
| `unread-badge` | Draw 1, 12 and 99+ within a round badge at 200% font scale and announce the full count |
| `faces` | Each face opens its conversation, with its own count, colour and unfinished words; hold a face to choose several |
| `private-notification` | The notification opens the private conversation |
| `invite-qr` | Invite with a QR read from the screen; nobody comes in from far away, nor until the admin says yes; everybody meets everybody |
| `text-everybody` | Write to the whole family, quick answers, "everybody has it" |
| `text-receive` | Receive words, and a notification when Lumbre is not on the screen |
| `notifications` | Each conversation has one notification with all that waits; it goes when it is read. The icon counts messages, and not Lumbre being on |
| `private-message` | Write to one person only; nobody else, and no notification, shows the words |
| `talk` | Hold to talk; the others hear live and end up with the whole recording |
| `sound` | Short local radio bursts with smooth edges. One opening before incoming speech, none for an empty turn. A note goes through the codecs and comes out the same; "Check the sound" tries loudspeaker, microphone and codec |
| `late-voice` | A voice that arrives minutes later gives a notification, and waits until somebody looks |
| `talk-with-keys` | Both volume keys held together talk while we are listening; at rest they do not open the microphone, and the volume stays as it was |
| `calls` | Once switched on, call one person and be called: answer, decline, close the microphone, hang up, a note of a missed one. The microphone opens only after both have said yes, and closes at the end. The sound goes straight from phone to phone, or through the relay when it cannot and both allow it. Without the headphones, or when something else needs the sound, the call waits until the person goes on |
| `volume` | Lumbre has its own volume: voices sound at it, the phone keeps its own, and the volume keys move that of Lumbre |
| `spent` | What Lumbre spends: the battery of the phone, how long it was awake, and what Lumbre did since one began to count |
| `signs` | Above each face: voices and messages that wait, an ear while they listen, and the roads that reach them |
| `export` | A tribe, or what is between two, goes to a folder that Android lets us choose, only after the lock of the phone has been opened again, and never on a phone without one: pages with voices, and photos; again adds only what is new |
| `animals-grow` | Somebody's animal grows with the days that both talk or see each other, a bowl says that it is hungry, and it can be switched off, which erases the days |
| `listen` | At rest it only rings; tapping plays what was said, and then what comes next; replay |
| `photo-send` | Take a photo, look at it, send it |
| `video-send` | Hold for a video, send it; no open copy stays behind |
| `two-videos` | A second video chosen while the first waits to be sent has a copy of its own: what goes is what was on the screen, and what is put away leaves nothing behind (Android 10+) |
| `photo-receive` | A photo arrives by itself, is shown, and can be saved |
| `nothing-stays` | When we leave a conversation or the fire, nothing of what it was drawn with stays in memory |
| `late-route` | A GPX file that is still being read when we go elsewhere, or close Lumbre, says nothing any more. In `outing`: of two files chosen one after the other, the last one counts, whichever is read first |
| `outing` | Bluetooth walkie (Android 12+) stays off until explicitly enabled. Check stale, repeated, untrusted, play-only and toggle commands and refusal without a headset. On hardware check locked screen, audio source, recipient list, calls, disconnect, 15-second cut-off and notification stop. Set off to a place chosen by name, on the map or with a GPX route: the others see it, when back, and the way, from the phone's own GPS. With Colmenar Viejo in the centre, Cerro San Pedro finds the nearby IGN summit even when CartoCiudad misses it. The personal map opened from + sends only the selected pin to Maps (intercepted in tests), without starting a shared outing. Garmin also offers GPX. Cancel before sharing. The profile stays over the conversation until it is put away; "I'm back" ends it |
| `waits-in-a-place` | On an outing, a message that somebody left in a place is said once we get there, with who left it; what was only for us is not in the notice. Tapped, it opens with its place on the map |
| `my-shadow` | My shadow writes down a walk or run of our own, also with the screen off and while an outing is shared: nobody else hears of it. It ends when the button is pressed. One that Android has cut off can go on. Against an earlier one the clock begins at the line, it says how far ahead one is, and the finish comes by itself, or a few metres before the recorded end when one presses Finish there. The voice can only be switched on with headphones, and is silent while those are not there |
| `mountain-guide` | On an outing, coming close to water, a hut, a pass or a peak gives one notice; the open map shows us with an arrow, what is around, the nearest of each with its distance, and the others who are out |
| `update-tribe` | An admin sends the version they run to the tribe, only if it is the published file; a member is offered it when Lumbre opens |
| `stop-sharing` | While somebody sees where we are, every screen and the notification say who, with a button to stop; the way is deleted from their phone. What is around one outing is not said on the next one, which has not said yet where it is |
| `update-states` | *Update the tribe* always says what is missing: written but not published, published and not tried here, or nothing new |
| `installer` | An update reaches Android's own question whether to install it |
| `late` | Somebody is not back in time: our own phone says so, until they are. An update does not replace the notice that they are back |
| `delete-everywhere` | Search, then withdraw your own message on both phones |
| `leave-in-a-place` | Hold your own message and leave it in a place: where on the map, and how near one has to be. The others know, and you can take it away again |
| `gallery` | A photo from the gallery reaches only whom it is for, even if Android closes the screen meanwhile; cancel sends nothing; it no longer says where it was taken |
| `quiet-rest` | After ten quiet minutes a voice rings instead of bursting out |
| `asks-after-closing` | After that, it asks at once to be allowed to go on with the screen off, and then not again for a week |
| `last-heard` | When somebody's phone was last heard |
| `rename` | Change name and animal |
| `second-admin` | Appoint an admin and take it back |
| `check-connection` | Compare the thirty digits |
| `server-move` | An admin moves the family to another server: a wrong one changes nothing, and nobody else has to do anything |
| `wifi-only` | Without the relay, over the same Wi-Fi |
| `no-coverage` | Without a network it does not try, and goes on by itself afterwards; and Lumbre asks once whether to look over Bluetooth, and again when something is sent |
| `bluetooth-choice` | What to do without coverage: ask, Bluetooth by itself, always, never (see below) |
| `direct-wifi` | Chosen like any other way to reach each other, it opens or looks for the network by itself, and choosing another closes it. A phone that cannot says so. That two phones find each other needs two real ones: see below |
| `orders-from-other-apps` | Other apps cannot make it listen |
| `rubbish` | Thousands of broken packets do not stop it |
| `not-confirmed` | Words handed back by somebody else say so until their author confirms them |
| `new-phone` | From far away nobody comes back; side by side, a person gets identity and history back on a new phone, and the old one falls silent |
| `remove` | Remove somebody; the family key changes |
| `wakes-after-update` | After an update it goes back to waiting by itself |
| `says-when-closed` | If Android closes Lumbre and does not let it begin again, a notification says that nothing arrives |
| `wakes-after-kill` | Allowed to go on with the screen off, it listens again by itself after Android has closed it |
| `wakes-after-restart` | After the phone restarts it goes back to waiting by itself |
| `stays-off` | Unless it had been switched off |
| `install-allow` | The first update takes us to Android's settings to allow it |
| `install-goes-on` | Back from there it goes on where it was; if it is not installed, Lumbre says so and offers to try again; a real newer file replaces this one |
| `install-done` | The new version runs, and can be sent to the tribe |
| `survives-update` | Nothing is lost in an update |
| `sealed-files` | No file on the phone can be read |
| `switch-off` | Switch off, and on again |
| `plans` | The drawer at the edge of a conversation: tasks that all see, tick and give to somebody, and events with their hour. Everything of ours together, also what is between two, and each with the name and colour of whose it is; one tribe or one person at a time if we like; before one writes it says who will see it; what is over stays. And a notice for whoever has something to do, which does not say what it is if it is private. That what is lost comes back is in `test/core/TasksTest.java` |
| `shopping` | Several things in one line with how much of each, in the order of the shop; it completes what we write, everybody sees what is bought, and what must be running out comes back with one tap |
| `bring` | `bring: eggs, 2 juice` in a message lights up, goes to the shopping list, and is seen in the conversation |
| `plugins` | Off until somebody turns one on; what a thing at home says is seen by all, too much radon gives a notice, and it goes when its phone takes it away. Reading a real sensor is tried by hand |
| `shared-costs` | A cost is shared, each phone shows the same few payments, a payment is noted down, and some pay together |
| `several-tribes` | A second tribe on the same phone: its own people, words and ears; what waits is seen from the other one; it survives a restart, and leaving it leaves the first as it was. A photo goes to the tribe where it was shown for, also if we go to another one while it is being sent. The map shows them all; counting where we talk more is off until we ask for it, and leaves nothing behind |
| `direct-expelled` | Whoever is no longer in a tribe leaves its direct Wi-Fi at once, also in a pocket, and does not open it again on a pulse or after a restart. In the other tribe it goes on |
| `trip` | A tribe for a trip: somebody far away comes in with a photo of the QR and a yes; the family stays closed |
| `leave` | Leave the family; nothing of it stays on the phone. Our own recordings in My shadow do, and can be seen and deleted without any tribe |
| `scanner` | The camera reads a QR that hangs in front of it, and closes |
| `scan-photo` | A photo of the QR, taken with any camera, does as well; one without a QR says so |
| `join` | Join somebody else's family |
| `is-it-really` | Somebody has a new phone: nothing is asked, and nobody can say yes, until they are together. "Ask me later" waits; "no" marks them, and nothing private goes to them; "yes" gives the conversation back |
| `used-qr` | A used QR lets nobody in |
| `removed` | What a removed phone shows, and clearing it |
| `come-back` | The QR that gives an identity back asks for no name, and works only next to the admin |

## The layers

1. **Decisions** (`./test.sh`, seconds): cryptography, and a simulated family with phones that are off, lost and stolen, on a
   network that loses one packet in five. `./test.sh 20` repeats it with other luck and at other hours: a fault that shows once in fifty counts.
2. **Attacks** (`AttackTest`): one test for every fault that was ever found, plus rubbish on every input.
3. **Do the tests notice?** (`test/mutants.py`): takes away one protection at a time and expects the tests to fail.
4. **Features** (`test/device/`): the table above, on the oldest and the newest Android we support.
   `upgrade.sh` starts a family with the last published version and checks that this one takes over without losing anything.

## What only real phones can tell

A whole day out with real GPS and a sleeping phone, voice and pictures between two real phones over **Bluetooth**, how loud and clear the sound is, a real camera reading a QR
from another screen, the battery over a day, and what each maker does to apps in the background. Try these by hand before giving a version to the family.
The last tap in Android's own installer and what happens when a permission is refused are not covered yet.

In a pull request that adds or changes something people can do, name the line of the table that proves it, or say how it was tried by hand.


On a paired fēnix 7 Pro, share a public landmark from Google Maps to Garmin Connect and compare the coordinates on the watch. With Maps missing, verify that GPX is offered without automatically opening another app. For GPX, save a named destination and a different finish separately. Import each in Garmin Explore, sync over Bluetooth with mobile data and Wi-Fi off, and compare the saved coordinates on the watch. Disconnect the phone and check native navigation to the saved point. A simulator cannot establish Bluetooth delivery, battery life or real navigation.
