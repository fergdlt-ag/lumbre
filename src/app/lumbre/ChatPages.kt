package app.lumbre

import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextPaint
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Date
import java.util.TreeSet
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min

/** The conversations: the row of them, what has been said in the one that is open, and writing in it. */
class ChatPages(a: MainActivity) : Pages(a) {
    private var open: Views? = null           // while one is on the screen
    private val drafts = HashMap<String, String>() // begun and not sent, one for each conversation

    private var camp = 0                      // the tribe of the open conversation
    private var circle = 0L                   // and which one it is there
    private var search = ""
    private var shown = 0
    private var drawn = ""

    private var around = ""                   // the other conversations that are drawn
    private var along = 0                     // how far their row was moved

    /** What an open conversation is drawn with. Nothing of it stays when it closes. */
    private class Views(
        val backdrop: FireView,
        val faces: LinearLayout,              // the other conversations
        val note: TextView,                   // above the conversation, what is not as usual
        val find: EditText,
        val chat: LinearLayout,
        val scroll: ScrollView,
        val writing: Writing
    )

    private class Writing(
        val bar: View,
        val line: EditText,
        val talk: Talk,
        val swap: () -> Unit                  // the microphone or "send", whichever makes sense now
    )

    fun isOpen() = open != null

    override fun leave() {
        open?.let { drafts[place()] = it.writing.line.text.toString() }
        open = null
        around = ""
        Radio.reading = ""
    }

    override fun refresh() {
        val r = Radio.on
        if (open == null) return
        if (r == null || r.hearth.me == 0 || r.hearth.others().isEmpty() || a.chosen.any { r.hearth.tribe.get(it)?.gone != false }) a.home()
        else draw(r, r.hearth)
    }

    /** From a conversation one goes to the fire, and there we speak to everybody. */
    override fun back(): Boolean {
        if (open == null) return false
        a.chosen.clear()
        a.home()
        return true
    }

    /** Somebody has it before their eyes again. */
    fun focused() = drawChat()

    fun messages(with: Set<Int>) {
        val r = Radio.on ?: return
        val people = TreeSet(with)
        a.leaveAll()
        camp = r.here.id
        a.chosen.clear()
        a.chosen.addAll(people)
        circle = r.hearth.circle(people)
        search = ""
        shown = 60
        drawn = ""
        val family = people.isEmpty()
        val root = LinearLayout(a)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor((if (family) 0xB310202C else 0xCC341C3E).toInt()) // another light, so that nobody mistakes one for the other
        root.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(4))
        val find = a.field(a.getString(R.string.search), "")
        find.visibility = View.GONE
        find.addTextChangedListener(Screen.watch {
            search = it
            drawChat()
        })
        val top = LinearLayout(a)
        val start = LinearLayout.LayoutParams(a.dp(48), a.dp(48))
        start.setMargins(0, a.dp(9), a.dp(4), 0)
        top.addView(a.backArrow(), start)
        val faces = LinearLayout(a)
        val row = HorizontalScrollView(a)
        row.isHorizontalScrollBarEnabled = false
        row.addView(faces)
        row.setOnScrollChangeListener { _, x, _, _, _ -> along = x }
        top.addView(row, LinearLayout.LayoutParams(0, Screen.WRAP, 1f))
        if (people.size == 1 && Phone.on(a)) top.addView(a.calls.button(people.first()), LinearLayout.LayoutParams(a.dp(56), a.dp(56)).also { it.setMargins(a.dp(4), a.dp(5), 0, 0) })
        root.addView(top)
        root.addView(a.outings.strip(), a.wide(4))
        val note = a.words(R.string.unlinked, 15, false)
        note.setPadding(a.dp(8), a.dp(4), a.dp(8), 0)
        root.addView(note)
        root.addView(find, a.wide(8))

        val chat = LinearLayout(a)
        chat.orientation = LinearLayout.VERTICAL
        chat.gravity = Gravity.BOTTOM
        val scroll = ScrollView(a)
        scroll.isFillViewport = true
        scroll.addView(chat, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP))
        root.addView(scroll, LinearLayout.LayoutParams(Screen.FILL, 0, 1f))

        val says = a.small(R.string.hold)
        val writing = writing(people, says)
        val bar = writing.bar
        root.addView(bar)
        says.gravity = Gravity.END
        says.setPadding(a.dp(8), 0, a.dp(8), a.dp(4))
        root.addView(says)
        val layers = FrameLayout(a)
        val behind = FireView(a)
        behind.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layers.addView(behind, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        layers.addView(root, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        a.plans.handle(layers, circle, people)
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            behind.foot = min(layers.height / 2, a.dp(196))
            behind.invalidate()
        }
        open = Views(behind, faces, note, find, chat, scroll, writing)
        a.show(layers, root)
        a.refresh()
    }

    /** Where one writes, with the plus on one side, and on the other the microphone until there is something to send. */
    private fun writing(people: Set<Int>, says: TextView): Writing {
        val family = people.isEmpty()
        val line = a.field(if (family) a.getString(R.string.write) else a.getString(R.string.write_to, a.names(people)), "")
        line.isSingleLine = false
        line.maxLines = 4
        line.setTextColor(FireView.CREAM)
        line.setHintTextColor(0xFFDCCFBE.toInt())
        line.background = a.round((if (family) 0xFF1B3341 else 0xFF2A1933).toInt(), 26)
        line.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val plus = RoundButton(a, RoundButton.PLUS)
        plus.show(false, a.getString(R.string.plus))
        plus.onChange = Consumer { plus() }
        val send = RoundButton(a, RoundButton.SEND)
        send.show(false, a.getString(R.string.send))
        send.onChange = Consumer { if (post(line.text.toString())) line.setText("") }
        val talk = Talk(a, says)
        val voice = talk.button
        val big = FrameLayout(a)
        big.addView(voice, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        big.addView(send, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        val swap = {
            val empty = voice.on || line.text.toString().trim { it <= ' ' }.isEmpty() // never from under a finger
            voice.visibility = if (empty) View.VISIBLE else View.INVISIBLE
            send.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        }
        line.addTextChangedListener(Screen.watch {
            val asks = Shop.asks(it)
            light(line.text, asks)
            send.show(false, a.getString(if (asks > 0) R.string.to_list else R.string.send))
            swap()
        })
        line.setText(drafts[place()] ?: "")
        swap()
        val bar = LinearLayout(a)
        bar.gravity = Gravity.CENTER_VERTICAL
        // Leave room to read the draft on a narrow phone, also with larger type.
        val compact = a.resources.configuration.screenWidthDp < 380 || a.resources.configuration.fontScale > 1.15f
        val add = a.dp(if (compact) 48 else 60)
        val large = a.dp(if (compact) 72 else 100)
        bar.addView(plus, LinearLayout.LayoutParams(add, add))
        bar.addView(line, LinearLayout.LayoutParams(0, Screen.WRAP, 1f))
        bar.addView(big, LinearLayout.LayoutParams(large, large))
        return Writing(bar, line, talk, swap)
    }

    /** A private conversation in another tribe. */
    fun messages(c: Camp, person: Int) {
        val r = Radio.on ?: return
        r.go(c)
        if (r.here === c) messages(setOf(person))
    }

    /** The one that somebody asked for before the radio was there. */
    fun open(h: Hearth, circle: Long) {
        if (circle == 0L) {
            messages(emptySet())
            return
        }
        val i = h.circles().firstOrNull { it.circle() == circle }
        val who = if (i != null) partners(h, i) else h.tasks.people(circle)
        if (i != null || who.isNotEmpty()) messages(who)
    }

    private fun partners(h: Hearth, i: Item): Set<Int> = if (i.family) emptySet() else i.list.filterTo(TreeSet()) { it != h.me }

    private fun place() = "$camp $circle"

    /** Everything that is not words or voice. */
    private fun plus() {
        val menu = Menu(a)
        menu.add("📷", R.string.camera) { a.photos.camera() }
        menu.add("⛰\uFE0F", R.string.outing) { a.outings.outing() }
        menu.add("🗺", R.string.personal_map) { a.personalMap() }
        for ((sign, text) in listOf("👍" to R.string.im_ok, "📍" to R.string.where, "🆘" to R.string.help)) menu.add(sign, text) { post(a.getString(text)) }
        menu.add("🔍", R.string.search) {
            open?.find?.let {
                val shown = it.visibility == View.VISIBLE
                it.setText("")
                it.visibility = if (shown) View.GONE else View.VISIBLE
                if (!shown) it.requestFocus()
            }
        }
        menu.show()
    }

    private fun post(text: String): Boolean {
        val h = Radio.on?.hearth ?: return false
        val to = TreeSet(a.chosen)
        var says = text
        if (Shop.asks(text) > 0) {
            val list = Shop.asked(text)
            if (Shop.read(list).isEmpty()) { // only the word: let us see the list
                a.plans.shopping()
                return true
            }
            h.tasks.need(to, list)
            says = Shop.CART + list
        }
        val ok = h.write(says, to)
        if (ok) a.sent()
        return ok
    }

    /** The open conversation, and the line above it that says what is not as usual. */
    private fun draw(r: Radio, h: Hearth) {
        val open = open ?: return
        open.writing.talk.draw(r)
        open.writing.swap()
        open.backdrop.listening = r.sounding()
        open.backdrop.invalidate()
        drawChat()
        drawFaces(open.faces, r, h)
        val alone = if (a.chosen.size == 1) h.tribe.get(a.chosen.first()) else null
        val apart = alone?.takeIf { h.unproven(it.id) || h.misses(it.id) } // something waits until we meet
        val cut = !r.linked && !r.nearby.wifi()
        val lines = ArrayList<String>()
        if (a.chosen.isNotEmpty()) {
            val held = h.unproven(a.chosen)
            lines.add(if (held.isNotEmpty()) a.getString(R.string.held_note, a.names(held)) else a.getString(if (apart != null) R.string.back_note else R.string.only_you, a.names(a.chosen)))
        }
        if (apart != null) lines.add(a.getString(R.string.together_now))
        if (cut) lines.add(if (r.nearby.blueCount() > 0) a.getString(R.string.blue_only, r.nearby.blueCount())
            else r.nearby.direct() ?: a.getString(if (r.nearby.blocked()) R.string.blue_enable else if (r.nearby.blueOn()) R.string.blue_looking else R.string.unlinked))
        open.note.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        open.note.text = lines.joinToString("\n")
        open.note.setOnClickListener(if (apart != null) View.OnClickListener { a.people.meet(r, h, apart) }
            else if (cut && r.nearby.blocked()) View.OnClickListener { a.more.reach(if (r.nearby.mode() == Reach.ASK) MorePages.ONCE else r.nearby.mode()) } else null)
    }

    /** The conversations: everybody, each person, and the groups that somebody has begun. Always in the same order. */
    private fun drawFaces(faces: LinearLayout, r: Radio, h: Hearth) {
        val others = h.others().map { it.id }
        val groups = h.circles().filter { !it.family }.map { partners(h, it) }.filter { it.size > 1 && others.containsAll(it) }.toMutableList()
        if (a.chosen.size > 1 && a.chosen !in groups) groups.add(TreeSet(a.chosen))
        val all = LinkedHashMap<Set<Int>, String>()
        all[emptySet()] = if (TribePages.many()) r.here.name() else a.getString(R.string.everybody)
        for (id in others) all[setOf(id)] = r.called(id)
        for (g in groups.sortedBy { it.toString() }) all[g] = a.names(g)
        val animals = all.keys.map { who -> who.map { h.tribe.get(it)?.animal ?: 0 }.toIntArray() }
        val now = all.toString() + animals.joinToString { it.contentToString() }
        if (around != now) {
            around = now
            faces.removeAllViews()
            for ((i, one) in all.entries.withIndex()) {
                val who = one.key
                val here = who == a.chosen
                val f = Face(a, one.value, animals[i], here) { if (!here) messages(who) }
                f.tag = h.circle(who)
                faces.addView(f)
                if (here) faces.post { // where it was, unless the open one would be out of sight
                    val row = f.parent?.parent as? View
                    row?.scrollTo(max(f.right - row.width, min(along, f.left)), 0)
                }
            }
        }
        for (i in 0 until faces.childCount) {
            val f = faces.getChildAt(i) as Face
            f.show(h.fresh(f.tag as Long))
        }
    }

    private fun drawChat() {
        val r = Radio.on ?: return
        val open = open ?: return
        val chat = open.chat
        val h = r.hearth
        if (Radio.screen && a.hasWindowFocus() && !a.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            h.read(circle)
            Radio.reading = Radio.place(r.here, circle)
            a.getSystemService(NotificationManager::class.java).cancel(Radio.reading, Notices.UNREAD)
        }
        a.outings.drawStrip(h, circle)
        val all = h.circle(circle, search).filter { it.kind != Item.VOICE || it.length == 0 || it.length >= 5 } // without the button touched by mistake
        val some = all.takeLast(shown)
        val now = "${all.size} $shown $search " + some.joinToString(" ") { state(h, it) }
        if (drawn == now) return // nothing new to draw
        drawn = now
        chat.removeAllViews()
        if (all.isEmpty()) chat.addView(a.words(if (search.isNotEmpty()) R.string.not_found else if (circle == 0L) R.string.no_notes else R.string.no_private, 17, false), a.wide(40))
        if (some.size < all.size) chat.addView(a.quiet(R.string.earlier) {
            shown += 200
            drawChat()
        }, a.wide(8))
        val clock = DateFormat.getTimeFormat(a)
        var before = ""
        for (i in some) {
            val day = if (DateUtils.isToday(i.time)) a.getString(R.string.today) else DateUtils.formatDateTime(a, i.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
            if (day != before) {
                val line = a.words(R.string.today, 14, false)
                line.text = day
                chat.addView(line, a.wide(12))
            }
            before = day
            chat.addView(bubble(r, i, clock.format(Date(i.time))), a.wide(8))
        }
        if (shown == 60) open.scroll.post { open.scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Everything that changes how a message looks. */
    private fun state(h: Hearth, i: Item): String {
        val s = "${i.id} ${i.kind} ${i.reached.size} ${i.length} ${i.unsure} ${i.guest} ${mineHeld(h, i)} ${h.missing(i)} ${h.pins.of(i)?.time} ${if (i.media()) h.progress(i) else 0}"
        if (i.kind != Item.OUTING) return s
        val w = h.outings.walk(i)
        return "$s ${a.outings.standing(w)} ${w.guards} ${w.points.size} ${w.plan != null}"
    }

    private fun mineHeld(h: Hearth, i: Item) = i.author == h.me && !i.family && h.unproven(i.list.asIterable()).isNotEmpty()

    /** Who has it, of those whom it is for. */
    private fun reached(h: Hearth, i: Item): String {
        val has = i.reached.filter { it != h.me }
        return if (i.family && has.size >= i.list.size - 1) a.getString(R.string.reached_all)
            else if (has.isNotEmpty()) a.getString(R.string.reached, a.names(has))
            else if (mineHeld(h, i)) a.getString(R.string.held)
            else a.getString(R.string.waiting, a.names(i.list.asIterable()))
    }

    private fun voice(r: Radio, i: Item) = if (i.time < r.now() - Voices.KEEP && (r.hearth.pins.of(i) == null || !r.hearth.pins.here(i))) a.getString(R.string.voice_gone)
        else if (r.hearth.missing(i)) "\u26a0  " + a.getString(R.string.voice_missing)
        else if (i.length == 0) a.getString(R.string.voice_coming)
        else "\u25b6  " + String.format("%d:%02d", i.length / 600, i.length / 10 % 60)

    private fun bubble(r: Radio, i: Item, time: String): View {
        val h = r.hearth
        if (i.kind == Item.DELETED) {
            val line = a.words(R.string.message_deleted, 14, false)
            line.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
            return line
        }
        val mine = i.author == h.me
        val under = (if (mine || !i.family && i.list.size == 2) "" else r.called(i.author) + "  ") + time +
            (if (mine) "  " + reached(h, i) else "") + (if (i.unsure || i.guest) "  " + a.getString(R.string.unsure) else "")
        val text = a.plain(if (i.kind == Item.TEXT) i.text else if (i.kind == Item.VOICE) voice(r, i) else "", 18f)
        text.setTextColor(if (mine) Screen.INK else FireView.CREAM)
        val small = a.plain(under, 13f)
        small.setTextColor(if (mine) Screen.INK else FireView.CREAM)
        val bubble = LinearLayout(a)
        bubble.orientation = LinearLayout.VERTICAL
        bubble.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
        bubble.background = a.round((if (mine) 0xFFFFD08A else if (i.family) 0xFF2F5A6E else 0xFF6B4A78).toInt(), 20)
        bubble.addView(text)
        bubble.addView(small)
        h.pins.of(i)?.let { p ->
            val where = a.plain(a.getString(R.string.pin_waits, p.near), 15f)
            where.setTextColor(if (mine) Screen.INK else FireView.CREAM)
            where.setPadding(0, a.dp(8), 0, a.dp(8))
            where.setOnClickListener { a.pins.open(i) }
            bubble.addView(where)
        }
        if (i.media()) a.photos.picture(bubble, text, h, i)
        if (i.kind == Item.TEXT && i.text.startsWith(Shop.CART)) bubble.setOnClickListener { a.plans.shopping() }
        if (i.kind == Item.OUTING) a.outings.route(bubble, text, h, i)
        if (i.kind == Item.VOICE) bubble.setOnClickListener {
            if (h.missing(i)) missing()
            if (i.length > 0) {
                a.volume.audible()
                r.play(i) // what there is of it
            }
        }
        if (text.text.startsWith("\u25b6")) text.textSize = 24f
        if (mine) bubble.setOnLongClickListener {
            held(h, i)
            true
        }
        val row = LinearLayout(a)
        row.gravity = Gravity.BOTTOM or (if (mine) Gravity.END else Gravity.START)
        row.setPadding(a.dp(if (mine) 48 else 0), 0, a.dp(if (mine) 0 else 48), 0)
        if (!mine) {
            val face = ImageView(a)
            face.setImageBitmap(Animal.portrait(a.dp(68), h.tribe.get(i.author)?.animal ?: 0))
            row.addView(face, LinearLayout.LayoutParams(a.dp(44), a.dp(44)))
        }
        row.addView(bubble)
        return row
    }

    /** What one can do with one's own message. */
    private fun held(h: Hearth, i: Item) {
        val names = ArrayList<String>()
        val jobs = ArrayList<() -> Unit>()
        fun offer(text: Int, job: () -> Unit) {
            names.add(a.getString(text))
            jobs.add(job)
        }
        val p = h.pins.of(i)
        if (h.pins.can(i)) {
            offer(if (p == null) R.string.pin_on else R.string.pin_move) { a.pins.choose(i) }
        }
        if (p != null) offer(R.string.pin_off) { h.pins.put(i, p.at(), 0) }
        offer(R.string.delete) {
            AlertDialog.Builder(a).setMessage(R.string.delete_sure).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> h.delete(i) }.show()
        }
        AlertDialog.Builder(a).setItems(names.toTypedArray()) { _, n -> jobs[n]() }.show()
    }

    /** Says plainly what is missing and why, and offers one more try. */
    fun missing() {
        AlertDialog.Builder(a).setTitle(R.string.missing_title).setMessage(R.string.missing_help)
            .setNegativeButton(R.string.guard_close, null)
            .setPositiveButton(R.string.retry) { _, _ ->
                Radio.on?.let {
                    it.visible(true) // looks for a connection first
                    val h = it.hearth
                    it.later({ h.retry() }, 1500)
                }
            }.show()
    }

    /** The word that sends something to the shopping list. */
    private class Lit : BackgroundColorSpan(Screen.FLAME) {
        override fun updateDrawState(p: TextPaint) {
            super.updateDrawState(p)
            p.color = Screen.INK
            p.isFakeBoldText = true
        }
    }

    companion object {
        /** The word that sends it to the shopping list lights up, so that it is clear where it goes. */
        private fun light(words: Editable, end: Int) {
            for (o in words.getSpans(0, words.length, Lit::class.java)) words.removeSpan(o)
            if (end > 0) words.setSpan(Lit(), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
