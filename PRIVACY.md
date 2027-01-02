# Privacy

Lumbre is a walkie-talkie and message exchange for small groups that know each other. This page is about both versions, that of Google Play and that of GitHub.

**In short:** there are no accounts, no ads and no statistics, and nothing of yours is sent to whoever makes Lumbre. What you say goes to the people you say it to, sealed on your phone and opened on theirs.

## What stays on the phones

Your name and animal, messages, voice, photos, videos, tasks, costs and outings live on your phone and on those of the people they were for. The conversations, their photos, voices and videos, the outings and the keys are in files sealed with a key that Android keeps. Some settings are not sealed, among them your name and animal: they are in the part of the phone that only Lumbre can read. Backups are off.

**My shadow**, the walks and runs that you record for yourself, never leaves the phone: not to your group, nor to the relay or a map. They are sealed too, and stay when you leave a group, until you delete them. Before **Start** the phone looks for the satellites only to see whether they are ready, and keeps nothing of it. While the question at the end is open it goes on writing, in case you go on; if you save, what came after the button is deleted. If you ask to hear the race in your headphones, the speech app of your Android gets those words, such as “twelve seconds ahead”, and no place. Lumbre only uses voices that, as that app says, need no internet.

**What Lumbre spends** counts pulses, packets and how long Bluetooth and Wi-Fi were in use, and reads the level of the battery. It has no names, places or hours, stays in the memory of this phone until Lumbre closes, and leaves it only if you copy it.

## What leaves your phone, and who sees it

| What | Who can read it | Why |
|---|---|---|
| Messages, voice, photos, videos, tasks, costs | The people of that conversation | To talk to them |
| Your precise location, with the screen off too | The people of the conversation where you started the outing. See *Outings* below | So that they know where you are |
| A message that you leave in a place: where on the map, and how near one has to be | The people whom that message was for. You do not hear who came by, and neither does anybody else | So that it comes out there |
| What a sensor at home says, its name and the time, if you turn on a plugin | The people of that tribe. The name can be that of a room | So that everybody knows |
| Your internet address, and when you send something | The relay, the server that passes the sealed packets along. It cannot open them. The first one is `broker.hivemq.com`, of HiveMQ; a group can use its own | Phones cannot reach each other directly over mobile networks |
| Your voice in a call, if you switch calls on and while your microphone is open | The person you talk to. Nothing is recorded or kept. If you both allow it, the relay passes the sealed sound along where there is no straight way, and then it can see that a call is going on, for how long, and between which addresses | To talk to them |
| The internet addresses of your phone, during a call | The person you talk to, from the moment that one of you has called and the other has answered | So that the sound can go straight from phone to phone |
| Whom an envelope is for | The other phones of your group, which may carry it without being able to open it | So that it arrives when you are not online at the same time |
| The area of the map that you look at, the places you search for, the areas around the way you plan and around where you are on an outing, and your internet address. The areas are asked for by themselves, also with the map closed. They are squares of the map, not your exact place nor the way you walk | The map services: Instituto Geográfico Nacional and CartoCiudad (Spain) and swisstopo (Switzerland) | To draw the map, find names, and tell you about water and huts nearby |
| Your internet address | GitHub, only from the version of GitHub, when it looks for updates | To update |

If you export your conversations, or hand a point to Google Maps or Garmin, that copy is outside Lumbre, under the rules of whoever keeps it.

## What Lumbre asks Android for

- **Microphone and camera:** when you speak, record, take a photo or scan a QR. In a call, from the moment you call or answer and the other one is there, until you hang up, also with the phone locked, unless you close your microphone. The headset walkie of an outing, once you turn it on for that outing, can also send your voice with the phone locked. It can begin when Android passes on the same Play or Play/Pause signal twice, 0.75 to 3 seconds apart. Lumbre cannot know who sent it: a headset that plays by itself, or another control, could do it too. So try the button first, and turn off autoplay on the headset.
- **Location:** for an outing, for My shadow from **Start** to **Finish** and also with the screen off, the map near you, and on older Androids to find phones over Bluetooth or direct Wi-Fi.
- **Notifications, Bluetooth, nearby Wi-Fi devices and working in the background:** to tell you when somebody calls, and to reach phones nearby.

You can refuse any of them. Whatever does not need it goes on working.

## Outings

While one lasts, your phone asks for its position every five minutes. The way can have gaps. It stops when you say that you are back, when you press **Stop sharing**, or by itself twelve hours after the time you gave.

If somebody has left you a message in a place, your phone looks for itself every 15 to 60 seconds when you are close to one. The others still get a point every five minutes, and nothing that tells them why.

- **You are back:** no new points. The way you walked stays in the conversation, on your phone and on theirs, and what they still lack can arrive later.
- **Stop sharing:** the outing is deleted too, on your phone and, by asking them, on theirs. A phone that is off or out of reach deletes it when it hears of it. A copy that somebody saved stays.

## How long, and how to delete

Voice and videos are kept for a month, except a voice that waits in a place, which stays until its author takes it back. Words and photos stay until their author deletes them: hold your message to ask every phone to delete it. A phone with a changed app, or a copy that somebody saved, may keep it. Of a sensor only the last values are kept. **More** lets you leave a group, which erases it from your phone. Uninstalling Lumbre erases what Lumbre keeps for itself on that phone. What you saved in the gallery or exported stays where you put it, and what you sent stays with the people you sent it to.

## Questions

[Open a ticket](https://github.com/fergdlt-ag/lumbre/issues). It is public: do not write anything private in it.

This page changes together with the app, and [its history](https://github.com/fergdlt-ag/lumbre/commits/main/PRIVACY.md) shows every change.
