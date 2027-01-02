package app.lumbre

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.util.TreeSet
import kotlin.math.min

/** The people of a tribe: who they are, letting somebody in, and the few questions about them that need a person. */
class PeoplePages(a: MainActivity) : Pages(a) {
    private var inviting = false             // our QR is on the screen
    private var entries = 0                  // how many had come in before
    private var ended: Hearth? = null        // the tribe that this screen says goodbye to

    private var knocked: AlertDialog? = null // the question about somebody who has scanned our QR
    private var knockedAs = ""               // and what we knew of them when we asked
    private var door: AlertDialog? = null    // we are at the door, and too far
    private var meeting: AlertDialog? = null // two phones look for each other
    private var met = 0                      // with this person
    private val asked = HashMap<Int, TreeSet<Long>>() // in each tribe, the phones about which we have asked whether they are theirs
    private var warnless = 0L                // the outing about which we have said that this phone cannot warn

    override fun leave() {
        ended = null
        inviting = false
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun back(): Boolean {
        if (!inviting) return false
        a.chosen.clear()
        a.home()
        return true
    }

    override fun refresh() {
        val r = Radio.on ?: return
        val h = r.hearth
        if (inviting || a.atFire() || a.inChat()) knock(r, h)
        if (a.atFire()) door(h)
        met(r, h)
        if (inviting && r.entries > entries) {
            Toast.makeText(a, a.getString(R.string.joined, r.entered), Toast.LENGTH_LONG).show()
            a.home()
        } else if (h.me != 0) questions(r, h)
    }

    fun family(r: Radio) {
        val h = r.hearth
        val menu = Menu(a)
        for (p in h.others()) menu.add("👤", r.called(p.id) + (if (p.admin) "  \u2605" else "") + "\n" + heard(p) + (if (h.admin()) "\n" + version(h, p) else "")) { person(r, h, p) }
        if (h.admin()) {
            menu.add("➕", R.string.invite) { invite(0) }
            menu.add("🚚", R.string.move) { a.tribes.move() }
        }
        menu.show(a.getString(R.string.family))
    }

    /** The last sign of life from their phone. It is not a promise that they are there now. */
    fun heard(p: Tribe.Person): String = if (p.heard == 0L) a.getString(R.string.not_heard) else a.getString(R.string.heard,
        DateUtils.getRelativeTimeSpanString(p.heard, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE))

    /** Only the admins are told. Who does not say it may have one from before that. */
    private fun version(h: Hearth, p: Tribe.Person): String = h.version(p.id).let { if (it == 0) a.getString(R.string.version_unknown) else a.getString(R.string.version_of, it) }

    private fun person(r: Radio, h: Hearth, p: Tribe.Person) {
        val menu = Menu(a)
        menu.add("💬", R.string.messages) { a.messages(setOf(p.id)) }
        menu.add("💾", R.string.take) { a.take.ask(r.here, p.id) }
        if (h.unproven(p.id) || h.misses(p.id)) menu.add("🤝", R.string.together) { meet(r, h, p) }
        menu.add("🔐", R.string.check) {
            val code = h.peers.code(p.device)
            if (code == null) a.toast(R.string.not_ready)
            else AlertDialog.Builder(a).setTitle(code).setMessage(R.string.compare).setPositiveButton(android.R.string.ok, null).show()
        }
        if (h.admin()) {
            menu.add("📱", R.string.new_phone) { invite(p.id) }
            menu.add(if (p.admin) "👤" else "⭐", if (p.admin) R.string.admin_off else R.string.admin_on) { h.appoint(p.id, !p.admin) }
            menu.add("🚫", R.string.expel) {
                AlertDialog.Builder(a).setMessage(a.getString(R.string.expel_sure, p.name))
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.expel) { _, _ -> h.expel(p.id) }.show()
            }
        }
        menu.show()
    }

    /** A QR for somebody new (0), or to give a person their place back on another phone. It works once, for ten minutes. */
    fun invite(person: Int) {
        val r = Radio.on ?: return
        val h = r.hearth
        if (!h.admin()) return
        a.leaveAll()
        inviting = true
        entries = r.entries
        val open = h.passing && person == 0
        a.window.addFlags((if (open) 0 else WindowManager.LayoutParams.FLAG_SECURE) or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val sharp = BitmapDrawable(a.resources, code(Qr.draw(r.invitation(person))))
        sharp.isFilterBitmap = false
        val v = ImageView(a)
        v.setImageDrawable(sharp)
        v.contentDescription = a.getString(R.string.invite_title)
        val side = min(a.resources.displayMetrics.widthPixels, a.resources.displayMetrics.heightPixels) - a.dp(56)
        val square = LinearLayout.LayoutParams(side, side)
        square.gravity = Gravity.CENTER_HORIZONTAL
        square.setMargins(0, a.dp(24), 0, a.dp(24))

        val page = a.page()
        page.addView(a.backArrow())
        val title = a.words(R.string.invite_title, 28, true)
        if (person != 0) title.text = a.getString(R.string.back_title, r.called(person))
        page.addView(title)
        page.addView(v, square)
        page.addView(a.words(if (person != 0) R.string.back_help else if (h.passing) R.string.passing_help else R.string.invite_help, 17, false))
        page.addView(a.button(R.string.done, true) { a.home() }, a.wide(24))
    }

    /** One point for each square, with the white border that scanners need. */
    private fun code(m: Array<BooleanArray>): Bitmap {
        val n = Qr.N + 8
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        for (y in 0 until Qr.N) for (x in 0 until Qr.N) if (m[y][x]) b.setPixel(x + 4, y + 4, Color.BLACK)
        return b
    }

    /** This phone no longer speaks for anybody. */
    fun over(r: Radio) {
        val h = r.hearth
        if (ended === h) return
        val p = h.tribe.get(h.me)
        if (!TribePages.many()) r.stop()
        a.leaveAll()
        ended = h
        val page = a.page()
        if (TribePages.many()) {
            val name = a.words(R.string.my_tribe, 28, true)
            name.text = r.here.name()
            page.addView(name)
        }
        page.addView(a.words(if (p != null && p.gone) R.string.expelled else R.string.replaced, 22, true), a.wide(80))
        page.addView(a.words(R.string.over_help, 17, false), a.wide(16))
        page.addView(a.button(if (TribePages.many()) R.string.leave else R.string.over_clear, true) { a.tribes.drop(Radio.on?.here) }, a.wide(32))
    }

    // ---------------------------------------------------------------- questions

    /** Somebody has scanned one of our QRs. Whoever has a photo of it could be asking: the admin says who it is. */
    private fun knock(r: Radio, h: Hearth) {
        val p = h.knocking().firstOrNull()
        val sure = p != null && h.sure(p.device)
        val now = if (p == null) "" else "${p.device} $sure"
        knocked?.let {
            if (it.isShowing) {
                if (now == knockedAs) return
                it.dismiss()
            }
        }
        if (p == null) return
        knockedAs = now
        val back = h.tribe.get(p.id)?.gone == false
        val help = (if (r.nearby.near(p.device)) "" else a.getString(R.string.knock_passing, p.name) + "\n\n") + a.getString(R.string.knock_help, h.peers.code(p.device) ?: "…")
        val b = AlertDialog.Builder(a).setCancelable(false)
            .setTitle(a.getString(if (back) R.string.knock_back else R.string.knock, p.name))
            .setMessage(if (sure) help else a.getString(R.string.knock_far, p.name))
            .setNegativeButton(R.string.keep_out) { _, _ -> h.letIn(p.device, false) }
        if (sure) b.setPositiveButton(R.string.let_in) { _, _ -> h.letIn(p.device, true) }
        else b.setNeutralButton(R.string.use_blue, null) // see "stay"
        knocked = stay(b.show())
    }

    /** The button in the middle does something, and leaves the question where it was. */
    private fun stay(d: AlertDialog): AlertDialog {
        val blue: Button? = d.getButton(AlertDialog.BUTTON_NEUTRAL)
        blue?.setOnClickListener { a.more.reach(MorePages.MEET) }
        return d
    }

    private fun door(h: Hearth) {
        val far = h.far()
        door?.let {
            if (it.isShowing) {
                if (far) return
                it.dismiss()
            }
        }
        if (far) door = stay(AlertDialog.Builder(a).setCancelable(false).setTitle(R.string.door).setMessage(R.string.door_far).setNeutralButton(R.string.use_blue, null).show())
    }

    /** Face to face with somebody: with that, a phone in their place can be told to be theirs, and what we two share goes back. */
    fun meet(r: Radio, h: Hearth, p: Tribe.Person) {
        met = p.id
        meeting = stay(AlertDialog.Builder(a).setTitle(R.string.together)
            .setMessage(a.getString(if (h.unproven(p.id)) R.string.together_them else R.string.together_us, p.name))
            .setNegativeButton(R.string.later, null).setNeutralButton(R.string.use_blue, null).show())
        met(r, h)
    }

    private fun met(r: Radio, h: Hearth) {
        val question = meeting?.takeIf { it.isShowing } ?: return
        val p = h.tribe.get(met)?.takeUnless { it.gone } // perhaps on yet another phone by now
        if (p == null) question.dismiss()
        if (p == null || !r.nearby.near(p.device)) return
        question.dismiss()
        asked(r).add(p.device)
        if (h.unproven(p.id)) isIt(r, h, p)
        else a.tell(R.string.together_ok)
    }

    /** Is this phone theirs? Only we two can say so. */
    private fun isIt(r: Radio, h: Hearth, p: Tribe.Person) {
        AlertDialog.Builder(a).setTitle(a.getString(if (h.namesake(p)) R.string.namesake else R.string.moved, p.name)).setMessage(a.getString(R.string.is_it, p.name))
            .setPositiveButton(R.string.it_is) { _, _ -> if (!h.confirm(p.id, true)) meet(r, h, p) } // we have gone apart meanwhile
            .setNegativeButton(R.string.not_sure, null)
            .setNeutralButton(R.string.it_is_not) { _, _ -> h.confirm(p.id, false) }.show()
    }

    private fun asked(r: Radio) = asked.getOrPut(r.here.id) { TreeSet() }

    /** The few questions that need a person. In a conversation, only those that cannot wait. */
    private fun questions(r: Radio, h: Hearth) {
        if (a.atFire() || a.inChat() && h.doubts().isNotEmpty()) ask(r, h)
        else if (a.inChat()) {
            asked(r).clear() // a later phone change needs its own question
            if (!guards(r, h)) a.updates.ask(h)
        }
    }

    /** One at a time, and never twice in a row. */
    private fun ask(r: Radio, h: Hearth) {
        val talked = h.talked() // first the family hears each other, and then there is time for the rest
        if (talked && !a.prefs.getBoolean("told", false)) {
            a.prefs.edit().putBoolean("told", true).apply()
            a.tell(R.string.memory_help)
            return
        }
        if (guards(r, h) || a.updates.ask(h)) return
        val doubts = h.doubts()
        asked(r).retainAll(doubts.mapTo(TreeSet()) { it.device })
        val here = doubts.firstOrNull { r.nearby.near(it.device) && asked(r).add(it.device) }
        if (here != null) { // now that we are together
            isIt(r, h, here)
            return
        }
        val others = h.others()
        if (talked && h.admin() && others.isNotEmpty() && others.none { it.admin } && !a.prefs.getBoolean("second", false)) {
            a.prefs.edit().putBoolean("second", true).apply()
            val menu = Menu(a)
            for (p in others) menu.add("👤", p.name) { h.appoint(p.id, true) }
            menu.add("⏰", R.string.later) { }
            menu.show(a.getString(R.string.second))
        }
    }

    /** Notifications are off, and somebody is out there. True if this has the screen now. */
    private fun guards(r: Radio, h: Hearth): Boolean {
        if (r.notices.canWarn()) return false
        val late = h.outings.late(true).firstOrNull { it.author != h.me }
        if (late != null) { // the warning itself: here is the only place left to say it
            AlertDialog.Builder(a).setTitle(a.getString(R.string.late, r.called(late.author))).setMessage(a.outings.standing(h.outings.walk(late)))
                .setPositiveButton(android.R.string.ok) { _, _ -> a.outings.map(late) }.show()
            return true
        }
        val out = h.outings.away()
        if (out == null || warnless == out.id) return false
        warnless = out.id
        AlertDialog.Builder(a).setTitle(a.getString(R.string.is_out, r.called(out.author))).setMessage(R.string.warnless)
            .setNegativeButton(R.string.later, null).setPositiveButton(R.string.warn_on) { _, _ -> a.noticeSettings() }.show()
        return true
    }
}
