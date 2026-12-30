package app.lumbre

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date
import java.util.TreeMap
import kotlin.math.max

/** Several tribes on one phone: the row over the fire, what we hear of each, coming into one more and leaving one. */
class TribePages(a: MainActivity) : Pages(a) {
    private var row: LinearLayout? = null
    private var fire: FireView? = null
    private var order: List<Int> = emptyList() // as it was when the fire came to the screen: nothing moves under a finger
    private var drawn = ""
    private var passing = false                // the one that we are about to light is for a trip
    private var valley: TribeMap? = null
    private var relay = RELAY                  // for the one that we are about to light

    /** Somebody who has something only for us, in a tribe that is not on the screen. */
    private class Alone(val camp: Camp, val person: Tribe.Person)

    /** Another screen takes our place. */
    override fun leave() {
        passing = false
        valley = null
        row = null
        fire = null
        drawn = ""
    }

    /** Is the row there? */
    fun shown() = row != null

    /** Whoever has only one tribe never sees this. */
    fun row(root: FrameLayout, fire: FireView) {
        if (!many()) return
        this.fire = fire
        fire.onPinch = Runnable { map() }
        order = all().sortedBy { rank(it) }.map { it.id } // the pinned ones, those with news, and the rest as they came
        val row = LinearLayout(a)
        this.row = row
        val along = HorizontalScrollView(a)
        along.isHorizontalScrollBarEnabled = false
        along.addView(row)
        val place = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, a.dp(ROW), Gravity.TOP)
        place.setMargins(a.dp(8), 0, a.dp(56), 0) // the button in the corner needs its place
        root.addView(along, place)
        along.setOnApplyWindowInsetsListener { v, i ->
            @Suppress("DEPRECATION") val top = i.systemWindowInsetTop
            v.translationY = (a.dp(8) + top).toFloat()
            fire.head = a.dp(ROW + 8) + top
            fire.invalidate()
            i
        }
    }

    private fun rank(c: Camp) = if (c.pinned()) 0 else if (c.hearth.fresh(true) > 0) 1 else 2

    override fun refresh() {
        val r = Radio.on ?: return
        valley?.let { for (i in 0 until it.childCount) mark(it.getChildAt(i) as Face, r) }
        val row = row ?: return
        val alone = TreeMap<Long, Alone>()
        for (c in r.camps) if (c !== r.here) for (p in c.hearth.others()) if (c.hearth.fresh(p.id) > 0) alone[p.device] = Alone(c, p)
        val now = r.camps.joinToString("") { "${it.id}${it.name()}${it === r.here}${animals(it).contentToString()}" } + alone.values.joinToString("") { it.person.name + it.person.animal }
        if (drawn != now) {
            drawn = now
            row.removeAllViews()
            row.addView(sign("\u26f0", R.string.tribe_map) { map() })
            for (id in order) row.addView(face(r.camp(id) ?: continue, r))
            for (one in alone.values) {
                val f = Face(a, one.camp.called(one.person.id), intArrayOf(one.person.animal), false) { a.messages(one.camp, one.person.id) }
                f.tag = one
                row.addView(f)
            }
            row.addView(sign("+", R.string.add_tribe) { add() })
        }
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            val tag = v.tag
            if (tag is Camp) mark(v as Face, r)
            else if (tag is Alone) (v as Face).show(tag.camp.hearth.fresh(tag.person.id))
        }
    }

    /** Tapped, we go there. Held, it asks how we want it. */
    private fun face(c: Camp, r: Radio): Face {
        val f = Face(a, c.name(), animals(c), c === r.here) { to(c) }
        f.setOnLongClickListener {
            settings(c)
            true
        }
        f.tag = c
        return f
    }

    /** What waits there, whether we hear it, and whether somebody speaks. */
    private fun mark(f: Face, r: Radio) {
        val c = f.tag as Camp
        val air = r.air()
        f.show(c.hearth.fresh(true))
        f.mark(r.listening && c.audible(), air != null && air.camp === c && !r.ours(air))
    }

    private fun sign(sign: String, says: Int, tap: View.OnClickListener): View {
        val t = a.words(says, 26, false)
        t.text = sign
        t.gravity = Gravity.CENTER
        t.contentDescription = a.getString(says)
        t.setOnClickListener(tap)
        t.layoutParams = LinearLayout.LayoutParams(a.dp(48), a.dp(66))
        return t
    }

    // ---------------------------------------------------------------- from further away

    /** All of them at once. To look at it changes nothing of what we hear. */
    fun map() {
        val r = Radio.on ?: return
        if (!many()) return
        a.leaveAll()
        val all = ArrayList(all())
        val valley = TribeMap(a) { to(all[it]) }
        this.valley = valley
        val p = Vault.prefs(a)
        val since = p.getLong("talk.since", 0)
        val talk = all.map { if (since > 0) p.getInt("talk.${it.id}", 0) else 0 }
        val most = max(1, talk.max()).toFloat()
        valley.show(all.map { face(it, r) }, FloatArray(all.size) { talk[it] / most })
        val root = FrameLayout(a)
        root.addView(valley, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val over = LinearLayout(a)
        over.orientation = LinearLayout.VERTICAL
        over.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(12))
        over.addView(View(a), LinearLayout.LayoutParams(0, 0, 1f))
        val how = a.words(R.string.talk_count, 15, false)
        if (since > 0) how.text = a.getString(R.string.talk_since, DateFormat.getDateInstance().format(Date(since)))
        how.minHeight = a.dp(48)
        how.gravity = Gravity.CENTER
        how.setOnClickListener {
            AlertDialog.Builder(a).setMessage(if (since > 0) R.string.talk_stop else R.string.talk_help)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(if (since > 0) R.string.talk_erase else R.string.talk_begin) { _, _ ->
                    if (since > 0) count(false)
                    else prove()
                }.show()
        }
        over.addView(how)
        root.addView(over, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        a.overlayArrow(root)
        a.show(root, over)
        refresh()
    }

    override fun back(): Boolean {
        if (valley == null) return false
        a.begin()
        return true
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.COUNT && well) count(true)
    }

    /** Whoever holds the phone for a moment should not begin to count for its owner. */
    @Suppress("DEPRECATION")
    private fun prove() {
        val i: Intent? = a.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(a.getString(R.string.talk_count), a.getString(R.string.talk_prove))
        if (i == null) count(true) // this phone has no lock
        else a.startActivityForResult(i, Bring.COUNT)
    }

    /** Begins at nothing, and leaves nothing behind. It never leaves this phone. */
    fun count(yes: Boolean) {
        val p = Vault.prefs(a)
        val e = p.edit()
        for (k in p.all.keys) if (k.startsWith("talk.")) e.remove(k)
        if (yes) e.putLong("talk.since", System.currentTimeMillis())
        e.commit()
        map()
    }

    /** We have said something here. */
    fun said() {
        val r = Radio.on ?: return
        val p = Vault.prefs(a)
        if (p.getLong("talk.since", 0) == 0L) return
        val k = "talk.${r.here.id}"
        p.edit().putInt(k, p.getInt(k, 0) + 1).apply()
    }

    /** Two of its people. Nobody yet: a fire. */
    private fun animals(c: Camp) = c.hearth.others().take(2).map { it.animal }.toIntArray()

    fun to(c: Camp) {
        val r = Radio.on ?: return
        r.go(c)
        a.home()
    }

    /** What is heard now, in plain words. */
    fun hears(): String {
        val names = Radio.on?.takeIf { it.listening }?.camps?.filter { it.audible() }?.map { it.name() } ?: emptyList()
        return if (names.isEmpty()) a.getString(R.string.resting) else a.getString(if (names.size == 1) R.string.hear_only else R.string.hear_many, names.joinToString(", "))
    }

    // ---------------------------------------------------------------- one tribe

    fun settings(c: Camp) {
        val says = arrayOf(a.getString(R.string.ears_here), a.getString(R.string.ears_always), a.getString(R.string.ears_rest))
        val menu = Menu(a)
        menu.add("👂", a.getString(R.string.ears_when) + "\n" + says[c.mode()]) {
            AlertDialog.Builder(a).setTitle(a.getString(R.string.ears_title, c.name()))
                .setSingleChoiceItems(says, c.mode()) { d, i ->
                    d.dismiss()
                    c.hear(i)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        menu.add("📌", if (c.pinned()) R.string.unpin else R.string.pin) {
            c.pin(!c.pinned())
            a.home()
        }
        menu.add("🔌", R.string.plugins) {
            val r = Radio.on
            r?.go(c)
            if (r != null && r.here === c) a.plugins.page()
        }
        menu.add("✏\uFE0F", R.string.tribe_name) { rename(c) }
        menu.add("💾", R.string.take) { a.take.ask(c, 0) }
        menu.add("🚪", R.string.leave) {
            AlertDialog.Builder(a).setMessage(a.getString(R.string.leave_one, c.name()))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave) { _, _ -> drop(c) }.show()
        }
        menu.show(c.name() + (if (c.hearth.passing) "\n" + a.getString(R.string.is_passing) else ""))
    }

    /** What is written there, as short as a name has to be. */
    private fun name(f: EditText) = Packet.fit(f.text.toString())

    private fun rename(c: Camp) {
        val f = a.field(a.getString(R.string.tribe_name), c.name())
        AlertDialog.Builder(a).setTitle(R.string.tribe_name).setView(f).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (name(f).isNotEmpty()) c.call(name(f))
                a.home()
            }.show()
    }

    /** One tribe leaves this phone. With the last one everything goes. */
    fun drop(c: Camp?) {
        if (c != null && Radio.on?.leave(c) == true) a.home()
        else a.joins.startOver()
    }

    // ---------------------------------------------------------------- one more

    fun add() {
        val menu = Menu(a)
        menu.add("🔳", R.string.join) { a.joins.scan() }
        menu.add("🔥", R.string.light) { a.joins.who(null) }
        menu.add("🎒", R.string.light_passing) {
            a.joins.who(null)
            passing = true
        }
        menu.show(a.getString(R.string.add_tribe))
    }

    /** While coming into one more: what we call it, and also the first, if it never needed a name. */
    fun names(page: LinearLayout): Array<EditText?> {
        val f = arrayOfNulls<EditText>(2)
        if (all().isEmpty()) return f
        page.addView(a.words(R.string.add_help, 16, false), a.wide(20))
        f[0] = a.field(a.getString(R.string.tribe_name), "")
        page.addView(f[0], a.wide(12))
        if (all().size == 1 && all()[0].nameless()) {
            f[1] = a.field(a.getString(R.string.tribe_first), "")
            page.addView(f[1], a.wide(12))
        }
        return f
    }

    /** False if one of them is missing. */
    fun named(all: Array<EditText?>): Boolean {
        val f = all.firstOrNull { it != null && name(it).isEmpty() } ?: return true
        f.error = a.getString(R.string.need_name)
        f.requestFocus()
        return false
    }

    /** Where one writes a server. */
    private fun address(now: String): EditText {
        val f = a.field("host:port", now)
        f.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        return f
    }

    /** What is written there, or null after saying that it is no server. */
    private fun address(f: EditText): String? {
        val place = f.text.toString().trim { it <= ' ' }
        if (place.matches(Regex(Keys.RELAY))) return place
        a.toast(R.string.relay_bad)
        return null
    }

    /** The family goes to another server. Only the one who does it has anything to do. */
    fun move() {
        val r = Radio.on ?: return
        val s = r.hearth.server()
        val f = address(s.now)
        val more = if (s.done) "" else "\n\n" + a.getString(R.string.moving, s.before)
        AlertDialog.Builder(a).setTitle(R.string.move).setMessage(a.getString(R.string.move_help) + more).setView(f)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val place = address(f)
                if (place != null && place != r.hearth.server().now) {
                    a.toast(R.string.up_wait)
                    r.relays.move(r.here, place) { ok -> if (!a.isFinishing) a.tell(if (ok) R.string.move_ok else R.string.move_bad) }
                }
            }.show()
    }

    fun askRelay() {
        val f = address(relay)
        AlertDialog.Builder(a).setTitle(R.string.own_relay).setMessage(R.string.relay_help).setView(f)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> address(f)?.let { relay = it } }.show()
    }

    /** A place for it on this phone. We come in as somebody new, with keys of our own: nothing said in one tribe means anything in another. */
    fun enter(invitation: Keys?, names: Array<EditText?>) {
        val more = Vault.any(a)
        if (!more) Vault.sweep(a)
        val id = Vault.fresh(a)
        val disk = Vault.disk(a, id)
        if (invitation == null && passing) disk.save("passing", byteArrayOf(1))
        val me = Peers(disk.load("peers"))
        me.changes()?.let { disk.save("peers", it) }
        val e = Vault.prefs(a).edit().putInt("here", id)
        if (more) e.putInt("camp.ears.$id", Camp.REST) // it begins at rest, like everything here
        names[0]?.let { e.putString("camp.$id", name(it)) }
        names[1]?.let { e.putString("camp.${all()[0].id}", name(it)) }
        e.commit()
        Vault.save(a, id, invitation ?: Keys.create(relay, Keys.today(), me.me)) // whoever lights the fire is its first admin
    }

    companion object {
        private const val ROW = 88

        /** A public test relay, so the app works on first launch. Any MQTT server can replace it. */
        private val RELAY = Server.OURS.last()

        private fun all(): List<Camp> = Radio.on?.camps ?: emptyList()

        @JvmStatic
        fun many() = all().size > 1

        /** A QR of a tribe that is already on this phone? Whoever shows it is one of its people. */
        @JvmStatic
        fun inside(k: Keys) = all().any { it.hearth.tribe.byDevice(k.inviter) != null }
    }
}
