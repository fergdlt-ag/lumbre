# Privacy

Lumbre is a walkie-talkie and message exchange for small groups that know each other. This page is about both versions, that of Google Play and that of GitHub.

**In short:** there are no accounts, no ads and no statistics, and nothing of yours is sent to whoever makes Lumbre. What you say goes to the people you say it to, sealed on your phone and opened on theirs.

## What stays on the phones

Your name and animal, messages, voice, photos, videos, tasks, costs and outings live on your phone and on those of the people they were for. The files are sealed with a key that Android keeps, and backups are off. There is no copy anywhere else.

## What leaves your phone, and who sees it

| What | Who can read it | Why |
|---|---|---|
| Messages, voice, photos, videos, tasks, costs | The people of that conversation | To talk to them |
| Your precise location, with the screen off too | The people of the conversation where you started the outing, until you stop it or it ends by itself | So that they know where you are |
| Your internet address, and when you send something | The relay, the server that passes the sealed packets along. It cannot open them. The first one is `broker.hivemq.com`, of HiveMQ; a group can use its own | Phones cannot reach each other directly over mobile networks |
| Whom an envelope is for | The other phones of your group, which may carry it without being able to open it | So that it arrives when you are not online at the same time |
| The area of the map that you look at, the places you search for, and your internet address | The map services: Instituto Geográfico Nacional and CartoCiudad (Spain) and swisstopo (Switzerland) | To draw the map and find names |
| Your internet address | GitHub, only from the version of GitHub, when it looks for updates | To update |

If you export your conversations, or hand a point to Google Maps or Garmin, that copy is outside Lumbre, under the rules of whoever keeps it.

## What Lumbre asks Android for

- **Microphone and camera:** when you speak, record, take a photo or scan a QR. The headset walkie of an outing can open the microphone with the screen locked, but only when you press, and only after you turn it on for that outing.
- **Location:** for an outing, the map near you, and on older Androids to find phones over Bluetooth or direct Wi-Fi.
- **Notifications, Bluetooth, nearby Wi-Fi devices and working in the background:** to tell you when somebody calls, and to reach phones nearby.

You can refuse any of them. Whatever does not need it goes on working.

## How long, and how to delete

Voice and videos are kept for a month. Words and photos stay until their author deletes them: hold your message to ask every phone to delete it. A phone with a changed app, or a copy that somebody saved, may keep it. **More** lets you leave a group, which erases it from your phone. Uninstalling Lumbre erases everything on that phone. What you sent stays with the people you sent it to.

## Questions

[Open a ticket](https://github.com/fergdlt-ag/lumbre/issues). It is public: do not write anything private in it.

This page changes together with the app, and [its history](https://github.com/fergdlt-ag/lumbre/commits/main/PRIVACY.md) shows every change.
