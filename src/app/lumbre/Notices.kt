package app.lumbre

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What Lumbre says outside its own screen. When, is decided by whoever calls: the radio, or a tribe. */
class Notices(private val radio: Radio) {
    private val main = Handler(Looper.getMainLooper())
    private var ringing = 0L // the voice that the one of somebody speaking is about

    private fun all() = radio.getSystemService(NotificationManager::class.java)

    private fun says(text: Int, vararg with: Any): String = if (with.isEmpty()) radio.getString(text) else radio.getString(text, *with)

    /** The kinds that Android shows in its settings, each with its own sound. */
    fun channels() {
        val nm = all()
        try {
            nm.deleteNotificationChannel("on") // up to 1.39 the one that is always there was counted on the icon
        } catch (e: SecurityException) {
            Log.w("lumbre", "channel", e)
        }
        fun add(id: String, name: Int, loud: Int, badge: Boolean) {
            val c = NotificationChannel(id, says(name), loud)
            if (!badge) c.setShowBadge(false)
            nm.createNotificationChannel(c)
        }
        add(STILL, R.string.ch_on, NotificationManager.IMPORTANCE_LOW, false)
        add(QUIET, R.string.ch_quiet, NotificationManager.IMPORTANCE_LOW, true)
        add(AIR, R.string.ch_air, NotificationManager.IMPORTANCE_HIGH, true)
        Updates.channels(radio, nm)
        add(NEAR, R.string.ch_near, NotificationManager.IMPORTANCE_DEFAULT, false)
        add(NOTES, R.string.messages, NotificationManager.IMPORTANCE_HIGH, true)
        val before = nm.getNotificationChannel("calls") // in 1.100 it had the sound, and was not heard: see Ringer
        val calls = NotificationChannel(CALLS, says(R.string.calls), wanted(before))
        calls.setSound(null, null)
        calls.enableVibration(false)
        calls.setShowBadge(false)
        nm.createNotificationChannel(calls)
        if (before != null) nm.deleteNotificationChannel("calls")
    }

    /** Whoever has silenced calls, or does not want to see them, has said so for the new kind too. */
    fun wanted(before: NotificationChannel?) = if (before == null) NotificationManager.IMPORTANCE_HIGH else min(before.importance, NotificationManager.IMPORTANCE_HIGH)

    /** May a call be heard? Only where it is also seen who it is: nobody can answer or decline what is nowhere. A test puts another kind here. */
    @JvmField var ringsIn = CALLS
    fun canRing() = all().areNotificationsEnabled() && (all().getNotificationChannel(ringsIn)?.importance ?: 0) >= NotificationManager.IMPORTANCE_DEFAULT

    /** Would a warning be seen? */
    fun canWarn(): Boolean {
        val c = all().getNotificationChannel(AIR)
        return all().areNotificationsEnabled() && c != null && c.importance != NotificationManager.IMPORTANCE_NONE
    }

    // ---------------------------------------------------------------- the one that is always there

    /** The small permanent notice that lets Android keep us alive. False if Android refuses. */
    fun stay(): Boolean {
        val seen = radio.watchers()
        val b = begin(STILL).setOngoing(true)
            .setContentTitle(if (seen == null) says(if (radio.listening) R.string.listening else R.string.resting) else says(R.string.share_on, seen))
            .setContentIntent(screen(0, "open"))
        val talks = radio.phone.calls.now?.takeIf { radio.phone.busy }
        if (talks != null) b.setContentTitle(says(R.string.call_with, radio.phone.name(talks))).setContentIntent(screen(22, "call"))
        if (seen != null) b.addAction(button(R.string.share_off, 8, "unshare"))
        val h = radio.headset
        if (h != null) {
            b.setContentText(says(if (h.live()) R.string.buds_live else R.string.buds_ready))
            b.addAction(button(R.string.buds_off, 11, "headsetOff"))
        } else b.addAction(if (radio.listening) button(R.string.rest, 5, "rest") else button(R.string.listen, 4, "listen"))
        val n = b.addAction(button(R.string.stop, 1, "stop")).build()
        try {
            if (Build.VERSION.SDK_INT >= 30) radio.startForeground(STAY, n,
                (if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
                    or (if (radio.listening) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
                    or (if (radio.walking || radio.nearby.placed()) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
                    or (if (h != null || talks != null && Screen.may(radio, Manifest.permission.RECORD_AUDIO)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
            else radio.startForeground(STAY, n)
            return true
        } catch (e: RuntimeException) {
            Log.w("lumbre", "foreground", e)
            return false
        }
    }

    /**
     * Lumbre was closed and cannot begin again by itself: nothing arrives until somebody opens it. That must not go unnoticed.
     * Most often Android does not let it, where it may not go on with the screen off. So the next time it is open, it asks for that.
     */
    fun shut(yes: Boolean = true) {
        if (!yes) return all().cancel(SHUT)
        Vault.prefs(radio).edit().putBoolean("shut", true).apply()
        all().notify(SHUT, long(NOTES, says(R.string.shut_title), says(R.string.shut_text)).setContentIntent(screen(24, "open")).build())
    }

    // ---------------------------------------------------------------- conversations

    /** Something has changed in the conversation of this message. */
    fun announce(c: Camp, i: Item, aloud: Boolean) {
        main.post { unread(c, i.circle(), aloud) }
    }

    /** Each conversation has one notification, with all that waits in it. It goes when it has been read, wherever that was. */
    fun unread(c: Camp, circle: Long, aloud: Boolean) {
        val place = Radio.place(c, circle)
        val waiting = c.hearth.unread(circle)
        if (waiting.isEmpty() || !radio.camps.contains(c) || Radio.screen && Radio.reading == place) {
            all().cancel(place, UNREAD)
            return
        }
        if (!aloud && Radio.screen) return // it is already seen inside
        val lines = Notification.InboxStyle()
        for (i in waiting.takeLast(6)) lines.addLine(if (i.family) c.called(i.author) + ": " + words(i) else words(i))
        val last = waiting[waiting.size - 1]
        all().notify(place, UNREAD, begin(if (Radio.screen) QUIET else NOTES).setContentTitle(c.title(c.called(last.author)))
            .setContentText(words(last)).setStyle(lines).setNumber(waiting.size).setWhen(last.time).setShowWhen(true).setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true).setOnlyAlertOnce(!aloud).setContentIntent(screen(1000 + (place.hashCode() and 0xFFFF), "notes $circle@${c.id}")).build())
        if (Radio.screen && aloud && !radio.recording && radio.speaking == null) chime()
    }

    /** With Lumbre open nothing should jump over what one is doing. A short sound is enough. */
    private fun chime() {
        val r = RingtoneManager.getRingtone(radio, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)) ?: return
        r.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
        r.play()
    }

    /** What may be said on a locked screen. Words meant only for some never show outside the app. */
    private fun words(i: Item): String {
        if (!i.family) return says(if (i.kind == Item.VOICE) R.string.private_voice else R.string.private_note)
        return when (i.kind) {
            Item.VOICE -> says(R.string.voice_note)
            Item.PHOTO -> says(R.string.photo)
            Item.VIDEO -> says(R.string.video)
            Item.OUTING -> says(R.string.outing_to, i.text)
            else -> i.text
        }
    }

    /** Somebody speaks while we rest. */
    fun ring(c: Camp, i: Item, most: Long) {
        ringing = i.id
        all().notify(RINGS, begin(AIR).setContentTitle(c.title(says(if (i.family) R.string.speaks else R.string.speaks_private, c.called(i.author))))
            .setContentText(says(R.string.tap_listen)).setAutoCancel(true).setTimeoutAfter(most)
            .setContentIntent(screen(6, "listen@${c.id}")).addAction(button(R.string.listen, 4, "listen@${c.id}")).build())
    }

    /** Somebody calls. It stays until somebody does something, or they stop. What is heard meanwhile comes from Ringer. */
    fun rings(name: String) = all().notify(CALL, begin(ringsIn).setContentTitle(says(R.string.call_in, name)).setContentText(says(R.string.call_tap)).setCategory(Notification.CATEGORY_CALL).setOngoing(true)
            .setContentIntent(screen(22, "call")).build())

    fun ringsNoMore() = all().cancel(CALL)

    fun missed(c: Camp, p: Tribe.Person) = all().notify("${c.id} ${p.device}", CALL, long(NOTES, c.title(c.called(p.id)), says(R.string.call_missed))
        .setContentIntent(screen(23, "notes ${c.hearth.circle(setOf(p.id))}@${c.id}")).build())

    /** We listen now. */
    fun answered() = all().cancel(RINGS)

    /** The message has been withdrawn, or is too old. */
    fun removed(c: Camp, i: Item) {
        if (i.kind == Item.OUTING) all().cancel("${i.id}", LATE)
        else lifted(c, i)
        announce(c, i, false) // what is left
        if (ringing == i.id) all().cancel(RINGS)
    }

    /** This tribe leaves the phone. */
    fun left(c: Camp) {
        val nm = all()
        for (n in nm.activeNotifications) if (n.tag?.startsWith("${c.id} ") == true) nm.cancel(n.tag, n.id)
    }

    // ---------------------------------------------------------------- outings

    /** Somebody is not back in time, or we are not. */
    fun late(c: Camp, i: Item) {
        val r = c.hearth.outings.walk(i)
        val mine = i.author == c.hearth.me
        val text = if (mine) says(R.string.back_ask) else says(R.string.late_text, DateFormat.getTimeFormat(radio).format(Date(r.due))) +
            "\n" + (if (r.seen() == 0L) says(R.string.not_seen) else says(R.string.seen_at, Radio.moment(radio, r.seen())))
        val n = long(AIR, if (mine) says(R.string.back_title_ask) else says(R.string.late, c.called(i.author)), text)
            .setContentIntent(screen(19, "notes ${i.circle()}@${c.id}"))
        if (mine) n.addAction(button(R.string.im_back, 6, "back")).addAction(button(R.string.hour_more, 7, "longer"))
        all().notify(if (mine) null else "${i.id}", LATE, n.build())
    }

    fun back(c: Camp, i: Item) {
        all().cancel("${i.id}", LATE)
        if (!Radio.screen) tell(RETURNED, c.title(says(R.string.app_name)), says(R.string.is_back, c.called(i.author)), "notes ${i.circle()}@${c.id}")
    }

    /** What we have just come close to, on an outing of this tribe. */
    fun near(c: Camp, some: List<Spot>, at: IntArray) {
        val said = some.take(4)
        var text = said.joinToString("\n") { whereabouts(it, at) }
        if (said.any { it.kind == Spot.WATER }) text += "\n" + says(R.string.near_dry)
        all().notify(CLOSE, long(NEAR, says(R.string.near_title, some[0].name), text).setContentIntent(screen(20, "outing@${c.id}")).build())
    }

    /** "Water: Fuente Fría, 350 m to the north". */
    private fun whereabouts(s: Spot, at: IntArray) = says(R.string.near_one, radio.resources.getStringArray(R.array.spots)[s.kind], s.name,
        max(10, (Spot.metres(at, s.at()) / 10).roundToLong() * 10), radio.resources.getStringArray(R.array.winds)[(Spot.way(at, s.at()) / 45).roundToInt() % 8])

    /** A message waits here for us. Its words stay inside if they are only for us. */
    fun waits(c: Camp, i: Item) {
        val text = if (i.kind == Item.TEXT && i.family) i.text else says(if (i.kind == Item.VOICE) R.string.pin_voice else R.string.private_note)
        all().notify("${c.id} ${i.id}", WAITS, long(NEAR, says(R.string.pin_title, c.called(i.author)), text).setContentIntent(screen(21, "pin ${i.id} ${c.hearth.pins.of(i)?.time}@${c.id}")).build())
    }

    fun lifted(c: Camp, i: Item) = all().cancel("${c.id} ${i.id}", WAITS)

    /** Our own outing is over. */
    fun home() {
        all().cancel(LATE)
        all().cancel(CLOSE)
    }

    // ---------------------------------------------------------------- the rest of what a tribe has to tell

    /** Somebody has come in, or knocks, or an update is ready: see Hearth. */
    fun news(c: Camp, what: Int, p: Tribe.Person) {
        val text = when (what) {
            Hearth.JOINED -> R.string.joined
            Hearth.MOVED -> R.string.moved
            Hearth.KNOCK -> R.string.knock
            Hearth.APPROVED -> Updates.NEWS
            Hearth.REPLACED -> R.string.replaced
            Hearth.EXPELLED -> R.string.expelled
            else -> 0
        }
        if (text == 0 || Radio.screen) return
        val update = what == Hearth.APPROVED
        tell(if (update) UPDATE else NEWS, c.title(says(R.string.app_name)), says(text, p.name), if (update) "update" else "open@${c.id}")
    }

    /** Too much radon, for example. Also with the screen on. */
    fun alarm(c: Camp, t: Thing) = tell(ALARM, c.title(t.name), says(R.string.radon_high, (t.says.getValue(Thing.RADON) / 100.0).roundToLong()), "things@${c.id}")

    /** Something to do, for us. As with messages, what is only for some never shows outside the app. */
    fun asked(c: Camp, by: Tribe.Person, t: Task) {
        if (!Radio.screen) tell(TASK, c.title(says(R.string.for_us, by.name)), if (t.family) t.text() else says(R.string.private_task), "plans ${t.circle()}@${c.id}")
    }

    /** There is no coverage, and Bluetooth might reach somebody. */
    fun noCoverage(blocked: Boolean) = tell(COVERAGE, says(R.string.no_cover), says(if (blocked) R.string.blue_enable else R.string.reach_tap), "reach")

    fun covered() = all().cancel(COVERAGE)

    // ---------------------------------------------------------------- what they are made of

    private fun begin(channel: String) = Notification.Builder(radio, channel).setSmallIcon(R.drawable.fire)

    private fun long(channel: String, title: String, text: String) =
        begin(channel).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)

    private fun tell(id: Int, title: String, text: String, action: String) =
        all().notify(id, long(NOTES, title, text).setContentIntent(screen(10 + id, action)).build())

    private fun button(text: Int, code: Int, action: String) = Notification.Action.Builder(null as Icon?, says(text), service(code, action)).build()

    /** Tapped, the radio does something. */
    fun service(code: Int, action: String): PendingIntent =
        PendingIntent.getService(radio, code, Intent(radio, Radio::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    /** Tapped, Lumbre opens there. */
    fun screen(code: Int, action: String): PendingIntent =
        PendingIntent.getActivity(radio, code, Intent(radio, MainActivity::class.java).setAction(action).putExtra("pass", MainActivity.pass(radio)), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        // the channels
        private const val STILL = "still"
        private const val QUIET = "quiet"
        private const val AIR = "air"
        private const val NEAR = "near"
        private const val NOTES = "notes"
        private const val CALLS = "rings"

        // One of each at a time, except those that also have a tag: conversations, who is late, and what waits in a place
        private const val STAY = 1
        const val UNREAD = 2
        private const val RINGS = 3
        private const val UPDATE = 5
        private const val TASK = 6
        private const val ALARM = 7
        private const val NEWS = 8
        private const val LATE = 9
        private const val CLOSE = 10
        private const val COVERAGE = 11
        private const val RETURNED = 12
        private const val WAITS = 13
        private const val CALL = 14
        private const val SHUT = 15
    }
}
