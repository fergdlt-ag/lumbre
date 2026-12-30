package app.lumbre

import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.TreeSet
import java.util.function.Consumer
import kotlin.math.abs

/** The fire: everybody in their place around it, what is said over it, and below it the ear, the button to talk and the messages. */
class FirePages(a: MainActivity) : Pages(a) {
    var fire: FireView? = null         // while it is on the screen
        private set
    private lateinit var warning: Button // something is missing
    private lateinit var first: Button   // what to do while we are alone or at the door
    private lateinit var dots: RoundButton
    private lateinit var badge: RoundButton.Badge
    private lateinit var inbox: View
    private lateinit var speaker: RoundButton
    private lateinit var hears: TextView // under it
    private lateinit var talk: Talk

    override fun leave() {
        fire = null
    }

    override fun refresh() {
        fire?.let { draw(it, Radio.on) }
    }

    fun home() {
        a.leaveAll()
        val fire = FireView(a)
        this.fire = fire
        fire.foot = a.dp(196)
        fire.onPick = Consumer { id ->
            val person = id.toInt()
            if (someoneElse(person)) {
                if (a.chosen.isEmpty()) a.messages(setOf(person))
                else choose(person)
            }
        }
        fire.onHold = Consumer { choose(it.toInt()) }
        val foot = LinearLayout(a)
        foot.orientation = LinearLayout.VERTICAL
        foot.setPadding(a.dp(8), 0, a.dp(8), a.dp(4))
        warning = a.quiet(R.string.missing) { a.chats.missing() } // only there when something is missing
        warning.background = a.round(0xFFFFD08A.toInt(), 26)
        warning.setTextColor(Screen.INK)
        warning.visibility = View.GONE
        foot.addView(warning, LinearLayout.LayoutParams(Screen.FILL, Screen.WRAP))
        first = a.button(R.string.invite, true) { // only there while we are alone or at the door
            Radio.on?.let { r ->
                if (r.hearth.me == 0) a.tribes.drop(r.here)
                else a.people.invite(0)
            }
        }
        first.visibility = View.GONE
        val middle = LinearLayout.LayoutParams(a.dp(220), Screen.WRAP)
        middle.gravity = Gravity.CENTER
        foot.addView(first, middle)
        foot.addView(controls())

        val root = FrameLayout(a)
        root.addView(fire, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        root.addView(foot, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP, Gravity.BOTTOM))
        foot.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> fire.controls(bottom - top) }
        dots = RoundButton(a, RoundButton.MORE)
        dots.onChange = Consumer { a.more.show() }
        root.addView(dots, FrameLayout.LayoutParams(a.dp(56), a.dp(56), Gravity.TOP or Gravity.RIGHT))
        a.below(dots, -8)
        a.tribes.row(root, fire)
        a.plans.handle(root)
        a.show(root, foot)
        a.refresh()
        a.more.arrive()
    }

    private fun someoneElse(person: Int): Boolean {
        val r = Radio.on
        return r != null && person != 0 && person != r.hearth.me
    }

    /** Several people at once: whoever is chosen here hears us, and nobody else. */
    private fun choose(person: Int) {
        if (!someoneElse(person)) return
        if (!a.chosen.remove(person)) a.chosen.add(person)
        a.refresh()
    }

    /** The bottom of the campfire: an ear to listen, a big button to talk, and the messages. */
    private fun controls(): LinearLayout {
        val ear = RoundButton(a, RoundButton.EARS)
        ear.onChange = Consumer { yes ->
            val r = Radio.on
            if (r == null) Radio.start(a)
            else if (yes) r.listen(r.here)
            else r.listen(false)
        }
        val letters = RoundButton(a, RoundButton.CHAT)
        letters.show(false, a.getString(R.string.messages))
        letters.onChange = Consumer { a.messages(a.chosen) }
        badge = RoundButton.Badge(a)
        val corner = FrameLayout(a)
        corner.addView(letters, FrameLayout.LayoutParams(a.dp(84), a.dp(84), Gravity.CENTER))
        corner.addView(badge, FrameLayout.LayoutParams(a.dp(30), a.dp(30), Gravity.TOP or Gravity.RIGHT))
        val underEar = a.small(R.string.resting)
        val underTalk = a.small(R.string.hold)
        talk = Talk(a, underTalk)
        inbox = under(corner, 84, a.small(R.string.messages))
        val bar = LinearLayout(a)
        bar.gravity = Gravity.BOTTOM
        bar.addView(under(ear, 84, underEar), LinearLayout.LayoutParams(0, Screen.WRAP, 1f))
        bar.addView(under(talk.button, 136, underTalk), LinearLayout.LayoutParams(0, Screen.WRAP, 1.5f))
        bar.addView(inbox, LinearLayout.LayoutParams(0, Screen.WRAP, 1f))
        speaker = ear
        hears = underEar
        return bar
    }

    private fun under(button: View, size: Int, words: TextView): LinearLayout {
        val all = LinearLayout(a)
        all.orientation = LinearLayout.VERTICAL
        all.gravity = Gravity.CENTER_HORIZONTAL
        all.addView(button, LinearLayout.LayoutParams(a.dp(size), a.dp(size)))
        words.minLines = 2
        words.maxLines = 2
        words.setAutoSizeTextTypeUniformWithConfiguration(11, 18, 1, TypedValue.COMPLEX_UNIT_DIP)
        all.addView(words, LinearLayout.LayoutParams(Screen.FILL, a.dp(46)))
        return all
    }

    private fun draw(fire: FireView, r: Radio?) {
        val ears = r?.sounding() == true
        speaker.show(ears, a.getString(if (ears) R.string.rest else R.string.listen))
        hears.text = if (TribePages.many()) a.tribes.hears() else a.getString(if (ears) R.string.listening else R.string.resting)
        talk.draw(r)
        val h = r?.hearth
        val company = h != null && h.me != 0 && h.others().isNotEmpty()
        fire.seats.clear()
        if (h == null || h.me == 0) badge.show(0)
        first.visibility = if (h == null || company) View.GONE else View.VISIBLE
        inbox.visibility = if (company) View.VISIBLE else View.INVISIBLE
        val (title, detail) = if (r == null) {
            seat(fire, 0, a.joins.ourName(), a.prefs.getInt("animal", 0), false)
            a.getString(R.string.off) to a.getString(R.string.off_help)
        } else if (r.hearth.me == 0) {
            seat(fire, 0, a.joins.ourName(), a.prefs.getInt("animal", 0), true)
            atTheDoor(r, r.hearth)
        } else atTheFire(fire, r, r.hearth)
        fire.talking = r != null && r.recording
        fire.listening = r?.sounding() == true
        dots.show(a.updates.ready(), a.getString(R.string.more))
        val lost = h?.missing() ?: 0
        warning.visibility = if (lost > 0) View.VISIBLE else View.GONE
        warning.text = "\u26a0  " + a.getString(R.string.missing, lost)
        fire.show(title, detail)
    }

    /** What is said over the fire, large and small, while nobody has let us in. */
    private fun atTheDoor(r: Radio, h: Hearth): Pair<String, String> {
        first.setText(R.string.again)
        if (h.lockedOut()) return a.getString(R.string.locked_out) to a.getString(R.string.locked_help)
        val code = h.doorCode()
        return a.getString(R.string.entering) to
            if (code != null) a.getString(R.string.entering_code, code) else a.getString(if (r.linked || r.near()) R.string.entering_help else R.string.unlinked)
    }

    /** Everybody in their place, and what is said over the fire, large and small. */
    private fun atTheFire(fire: FireView, r: Radio, h: Hearth): Pair<String, String> {
        val ours = (if (r.blueCount() > 0) Roads.BLUE else 0) or (if (r.near()) Roads.WIFI else 0) or (if (r.linked) Roads.NET else 0)
        sign(seat(fire, h.me, h.name, h.animal, true), IntArray(2), r.sounding(), ours, null)
        val others = h.others()
        a.chosen.retainAll(others.mapTo(TreeSet()) { it.id })
        val now = r.speaking ?: r.air()
        val there = now != null && now.camp != null && now.camp !== r.here // in another tribe
        val voice = now?.item?.takeIf { !there && !r.ours(now) }
        val who = voice?.author ?: 0
        for (p in others) {
            val awake = p.awake(r.now())
            val s = seat(fire, p.id, r.called(p.id), p.animal, awake)
            s.speaking = p.id == who
            s.unproven = h.unproven(p.id)
            val b = if (a.prefs.getBoolean("grow", true)) h.bond(p.id) else null
            if (b != null) s.size = b.size
            sign(s, h.waiting(p.id), awake && p.ears, if (awake) r.roads(p.device) else 0, b)
        }
        val alone = others.isEmpty()
        val missed = who != 0 && r.speaking == null
        first.setText(R.string.invite)
        badge.show(if (alone) 0 else h.fresh())
        val title = if (r.recording) a.getString(R.string.talking)
            else if (voice != null) a.getString(if (voice.family) R.string.speaks else R.string.speaks_private, r.called(who))
            else if (a.chosen.isNotEmpty()) a.getString(R.string.only_for, a.names(a.chosen))
            else if (alone) a.getString(R.string.alone)
            else if (TribePages.many()) r.here.name()
            else a.getString(R.string.hello)
        val held = h.unproven(a.chosen)
        val still = !r.recording && !missed // nothing that is more urgent
        val close = r.blueCount()
        val one = if (a.chosen.size == 1) h.tribe.get(a.chosen.first()) else null
        val detail = if (still && !r.linked && close > 0) a.getString(R.string.blue_only, close) // the most important first
            else if (still && !r.linked && !alone && r.blueOn()) a.getString(R.string.blue_looking)
            else if (there && !r.recording && !r.ours(now))
                a.getString(if (r.speaking !== now) R.string.speaks_there else if (now.item?.family == true) R.string.speaks else R.string.speaks_private, r.called(now))
            else if (still && abs(r.now() - Keys.wrongClock) < 15 * 60_000) a.getString(R.string.wrong_clock)
            else if (held.isNotEmpty()) a.getString(R.string.held_note, a.names(held))
            else if (still && one != null) a.people.heard(one)
            else a.getString(if (r.recording) R.string.release
                else if (alone) R.string.alone_help
                else if (missed) R.string.tap_speaker
                else if (!r.linked) (if (r.near()) R.string.near else R.string.unlinked)
                else if (h.returning()) R.string.coming_back
                else if (a.chosen.isNotEmpty()) R.string.only_help
                else R.string.tap_face)
        return title to detail
    }

    private fun seat(fire: FireView, person: Int, name: String, kind: Int, awake: Boolean): FireView.Seat {
        val s = FireView.Seat()
        s.id = person.toLong()
        s.name = name
        s.animal = kind
        s.awake = awake
        s.chosen = person in a.chosen
        fire.seats.add(s)
        return s
    }

    /** The signs above a face: what waits for us from them, whether they listen, and how they can be reached. */
    private fun sign(s: FireView.Seat, waiting: IntArray, ears: Boolean, roads: Int, b: Bond?) {
        val hunger = b?.hunger ?: Bond.FED
        val all = intArrayOf(waiting[0], waiting[1], if (ears) 1 else 0, roads and Roads.BLUE, roads and Roads.WIFI, roads and Roads.NET, if (hunger == Bond.HUNGRY) 1 else 0, if (hunger == Bond.STARVING) 1 else 0)
        val says = a.resources.getStringArray(R.array.signs)
        val words = arrayListOf(s.name)
        for (k in 0 until Symbol.ALL) {
            s.signs[k] = all[k]
            if (all[k] > 0) words.add(says[k] + (if (k <= Symbol.NOTE) " ${all[k]}" else ""))
        }
        if (b != null) words.add(a.resources.getStringArray(R.array.sizes)[b.size])
        s.says = words.joinToString(", ")
    }
}
