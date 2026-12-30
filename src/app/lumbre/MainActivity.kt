package app.lumbre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.TreeSet
import java.util.function.Consumer
import kotlin.math.abs

/** The screens: welcome, who are you, the fire, the invitation, the scanner, the messages. */
class MainActivity : Screen() {
    @JvmField val outings = OutingPages(this)
    val updates = Updates(this)
    val take = TakePages(this)
    val tribes = TribePages(this)
    val plugins = PluginPages(this)
    val plans = PlanPages(this)
    val photos = PhotoPages(this)
    val chats = ChatPages(this)
    val people = PeoplePages(this)
    @JvmField val joins = JoinPages(this)
    val more = MorePages(this)
    val volume = Volume(this)
    private val pages = listOf(plans, outings, photos, chats, tribes, plugins, take, volume, joins, more, people) // Back goes to the first that wants it

    // On the fire, while it is there
    private var fire: FireView? = null
    private lateinit var first: Button
    private lateinit var warning: Button
    private lateinit var dots: RoundButton
    private lateinit var badge: RoundButton.Badge
    private lateinit var inbox: View

    // Under it
    private var speaker: RoundButton? = null
    private var hears: TextView? = null
    private var talk: Talk? = null

    // What to open as soon as the radio is there
    private var pendingChat: Long? = null
    private var pendingCamp = -1
    private var pendingThings = false         // the page of the things at home
    private var pendingPlans = false          // the drawer, once the conversation is there
    private var restoreChat = false

    val chosen: MutableSet<Int> = TreeSet()   // who hears us; nobody named means everybody
    var returnChat = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys are for the voices, also while nobody speaks
        photos.clean()
        if (b != null) {
            for (p in pages) p.restore(b)
            b.getIntArray("chosen")?.let { chosen.addAll(it.asIterable()) }
        }
        if (!Vault.any(this)) {
            joins.welcome()
            return
        }
        home()
        if (b != null) {
            restoreChat = b.getBoolean("chat")
            if (b.containsKey("pending")) pendingChat = b.getLong("pending")
            return
        }
        val action = intent.action
        if (!prefs.getBoolean("off", false) && (action == null || action == Intent.ACTION_MAIN || action == "open") && Vault.camps(this).size < 2) // with several, the fire: there they all are
            pendingChat = 0L
        obey(intent)
    }

    /** If Android closes us while the gallery is open, a photo for one person must not end up with everybody. */
    override fun onSaveInstanceState(b: Bundle) {
        super.onSaveInstanceState(b)
        for (p in pages) p.save(b)
        b.putIntArray("chosen", chosen.toIntArray())
        b.putBoolean("chat", inChat() || pages.any { it.viewing } && returnChat || restoreChat)
        pendingChat?.let { b.putLong("pending", it) }
    }

    /** Follows the notification that was tapped. */
    private fun obey(i: Intent) {
        val all = i.action ?: ""
        if (!Vault.any(this) || pass(this) != i.getStringExtra("pass")) return
        val at = all.indexOf('@')
        pendingCamp = if (at < 0) -1 else all.substring(at + 1).toInt()
        val a = if (at < 0) all else all.substring(0, at)
        val r = Radio.on
        if (a == "outing") window.decorView.post { outings.outing() }
        else if (a == "things") {
            pendingThings = true
            refresh()
        } else if (a == "open") refresh()
        else if (a.startsWith("notes ") || a.startsWith("plans ")) {
            pendingPlans = a.startsWith("plans ")
            pendingChat = a.substring(6).toLong()
            restoreChat = false
            refresh()
        } else if (updates.obey(a) || r == null) return
        else if (a == "listen") r.listen(if (pendingCamp < 0) r.here else r.camp(pendingCamp))
        else if (a == "reach") {
            if (r.mode() == Reach.ASK) more.offer()
            else more.reach(r.mode())
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        obey(i)
    }

    override fun onResume() {
        super.onResume()
        for (p in pages) p.resume()
        Radio.screen = true
        Radio.watcher = Runnable { refresh() }
        if (Vault.any(this)) {
            val r = Radio.on
            if (r == null) Radio.start(this) // at rest: it stays silent until you choose to listen
            else r.visible(true)
        }
        refresh()
    }

    override fun onPause() {
        Radio.screen = false
        Radio.reading = ""
        Radio.watcher = null
        Radio.on?.let {
            it.talk(false, chosen)
            it.visible(false)
        }
        for (p in pages) p.pause()
        super.onPause()
    }

    @Deprecated("The way back on every Android that we know")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (pages.none { it.back() }) super.onBackPressed()
    }

    override fun onDestroy() {
        for (p in pages) p.end()
        super.onDestroy()
    }

    /** From a picture or a map to where we were. */
    fun goBack() {
        if (returnChat && Radio.on != null) messages(chosen)
        else begin()
    }

    /** The first screen: the fire, or the welcome if there is none. */
    fun begin() {
        if (Vault.any(this)) home()
        else joins.welcome()
    }

    @Suppress("DEPRECATION")
    fun backArrow(): View {
        val arrow = RoundButton.Back(this) { onBackPressed() }
        arrow.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        return arrow
    }

    fun overlayArrow(root: FrameLayout) {
        val arrow = backArrow()
        root.addView(arrow, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.LEFT))
        below(arrow, 8)
    }

    /** Keeps a view in a corner clear of the status bar. */
    @Suppress("DEPRECATION")
    private fun below(corner: View, aside: Int) = corner.setOnApplyWindowInsetsListener { v, i ->
        v.translationX = (dp(aside) + (if (aside > 0) i.systemWindowInsetLeft else -i.systemWindowInsetRight)).toFloat()
        v.translationY = (dp(8) + i.systemWindowInsetTop).toFloat()
        i
    }

    /** Another screen comes: this one lets go of everything it has. */
    fun leaveAll() {
        hears = null
        for (p in pages) {
            p.leave()
            p.viewing = false
        }
        fire = null
        speaker = null
        talk = null
    }

    // ---------------------------------------------------------------- 2. the fire

    fun home() {
        leaveAll()
        val fire = FireView(this)
        this.fire = fire
        fire.foot = dp(196)
        fire.onPick = Consumer { id ->
            val person = id.toInt()
            if (someoneElse(person)) {
                if (chosen.isEmpty()) messages(setOf(person))
                else choose(person)
            }
        }
        fire.onHold = Consumer { choose(it.toInt()) }
        val foot = LinearLayout(this)
        foot.orientation = LinearLayout.VERTICAL
        foot.setPadding(dp(8), 0, dp(8), dp(4))
        warning = quiet(R.string.missing) { chats.missing() } // only there when something is missing
        warning.background = round(0xFFFFD08A.toInt(), 26)
        warning.setTextColor(INK)
        warning.visibility = View.GONE
        foot.addView(warning, LinearLayout.LayoutParams(FILL, WRAP))
        first = button(R.string.invite, true) { // only there while we are alone or at the door
            Radio.on?.let { r ->
                if (r.hearth.me == 0) tribes.drop(r.here)
                else people.invite(0)
            }
        }
        first.visibility = View.GONE
        val middle = LinearLayout.LayoutParams(dp(220), WRAP)
        middle.gravity = Gravity.CENTER
        foot.addView(first, middle)
        foot.addView(controls())

        val root = FrameLayout(this)
        root.addView(fire, FrameLayout.LayoutParams(FILL, FILL))
        root.addView(foot, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        foot.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> fire.controls(bottom - top) }
        dots = RoundButton(this, RoundButton.MORE)
        dots.onChange = Consumer { more.show() }
        root.addView(dots, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP or Gravity.RIGHT))
        below(dots, -8)
        tribes.row(root, fire)
        plans.handle(root)
        show(root, foot)
        refresh()
        more.arrive()
    }

    private fun someoneElse(person: Int): Boolean {
        val r = Radio.on
        return r != null && person != 0 && person != r.hearth.me
    }

    /** Several people at once: whoever is chosen here hears us, and nobody else. */
    private fun choose(person: Int) {
        if (!someoneElse(person)) return
        if (!chosen.remove(person)) chosen.add(person)
        refresh()
    }

    /** The bottom of the campfire: an ear to listen, a big button to talk, and the messages. */
    private fun controls(): LinearLayout {
        val ear = RoundButton(this, RoundButton.EARS)
        ear.onChange = Consumer { yes ->
            val r = Radio.on
            if (r == null) Radio.start(this)
            else if (yes) r.listen(r.here)
            else r.listen(false)
        }
        val letters = RoundButton(this, RoundButton.CHAT)
        letters.show(false, getString(R.string.messages))
        letters.onChange = Consumer { messages(chosen) }
        badge = RoundButton.Badge(this)
        val corner = FrameLayout(this)
        corner.addView(letters, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
        corner.addView(badge, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.RIGHT))
        val underEar = small(R.string.resting)
        val underTalk = small(R.string.hold)
        val talk = Talk(this, underTalk)
        inbox = under(corner, 84, small(R.string.messages))
        val bar = LinearLayout(this)
        bar.gravity = Gravity.BOTTOM
        bar.addView(under(ear, 84, underEar), LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(under(talk.button, 136, underTalk), LinearLayout.LayoutParams(0, WRAP, 1.5f))
        bar.addView(inbox, LinearLayout.LayoutParams(0, WRAP, 1f))
        speaker = ear
        hears = underEar
        this.talk = talk
        return bar
    }

    private fun under(button: View, size: Int, words: TextView): LinearLayout {
        val all = LinearLayout(this)
        all.orientation = LinearLayout.VERTICAL
        all.gravity = Gravity.CENTER_HORIZONTAL
        all.addView(button, LinearLayout.LayoutParams(dp(size), dp(size)))
        words.minLines = 2
        words.maxLines = 2
        words.setAutoSizeTextTypeUniformWithConfiguration(11, 18, 1, TypedValue.COMPLEX_UNIT_DIP)
        all.addView(words, LinearLayout.LayoutParams(FILL, dp(46)))
        return all
    }

    /** Without us. */
    fun names(people: Iterable<Int>): String {
        val r = Radio.on ?: return ""
        return people.filter { it != r.hearth.me }.joinToString(", ") { r.called(it) }
    }

    // ---------------------------------------------------------------- what the radio knows

    /** Paints it. Called whenever anything changes. */
    fun refresh() {
        val r = Radio.on
        if (r != null && (elsewhere(r) || opened(r.hearth))) return
        fire?.let { drawFire(it, r) }
        for (p in pages) p.refresh()
    }

    /** Should there be another screen? True if there is one now. */
    private fun elsewhere(r: Radio): Boolean {
        if (pendingCamp >= 0) {
            val to = r.camp(pendingCamp)
            pendingCamp = -1
            if (to != null && to !== r.here) {
                r.go(to)
                home()
                return true
            }
        }
        if (pendingThings && r.hearth.me != 0) {
            pendingThings = false
            plugins.page()
            return true
        }
        if (TribePages.many() && fire != null && !tribes.shown()) { // the second one has come
            home()
            return true
        }
        if (r.hearth.closed) people.over(r)
        return r.hearth.closed
    }

    /** The conversation that somebody asked for before the radio was there. */
    private fun opened(h: Hearth): Boolean {
        if (pendingChat == null && !restoreChat) return false
        val target = pendingChat
        pendingChat = null
        restoreChat = false
        if (h.me == 0 || h.others().isEmpty()) return false
        if (target == null) messages(chosen)
        else chats.open(h, target)
        if (pendingPlans && inChat()) plans.open()
        pendingPlans = false
        return inChat()
    }

    private fun drawFire(fire: FireView, r: Radio?) {
        val ears = r?.sounding() == true
        speaker?.show(ears, getString(if (ears) R.string.rest else R.string.listen))
        hears?.text = if (TribePages.many()) tribes.hears() else getString(if (ears) R.string.listening else R.string.resting)
        talk?.draw(r)
        val h = r?.hearth
        val company = h != null && h.me != 0 && h.others().isNotEmpty()
        fire.seats.clear()
        if (h == null || h.me == 0) badge.show(0)
        first.visibility = if (h == null || company) View.GONE else View.VISIBLE
        inbox.visibility = if (company) View.VISIBLE else View.INVISIBLE
        val (title, detail) = if (r == null) {
            seat(fire, 0, joins.ourName(), prefs.getInt("animal", 0), false)
            getString(R.string.off) to getString(R.string.off_help)
        } else if (r.hearth.me == 0) {
            seat(fire, 0, joins.ourName(), prefs.getInt("animal", 0), true)
            atTheDoor(r, r.hearth)
        } else atTheFire(fire, r, r.hearth)
        fire.talking = r != null && r.recording
        fire.listening = r?.sounding() == true
        dots.show(updates.ready(), getString(R.string.more))
        val lost = h?.missing() ?: 0
        warning.visibility = if (lost > 0) View.VISIBLE else View.GONE
        warning.text = "\u26a0  " + getString(R.string.missing, lost)
        fire.show(title, detail)
    }

    /** What is said over the fire, large and small, while nobody has let us in. */
    private fun atTheDoor(r: Radio, h: Hearth): Pair<String, String> {
        first.setText(R.string.again)
        if (h.lockedOut()) return getString(R.string.locked_out) to getString(R.string.locked_help)
        val code = h.doorCode()
        return getString(R.string.entering) to
            if (code != null) getString(R.string.entering_code, code) else getString(if (r.linked || r.near()) R.string.entering_help else R.string.unlinked)
    }

    /** Everybody in their place, and what is said over the fire, large and small. */
    private fun atTheFire(fire: FireView, r: Radio, h: Hearth): Pair<String, String> {
        val ours = (if (r.blueCount() > 0) Roads.BLUE else 0) or (if (r.near()) Roads.WIFI else 0) or (if (r.linked) Roads.NET else 0)
        sign(seat(fire, h.me, h.name, h.animal, true), IntArray(2), r.sounding(), ours, null)
        val others = h.others()
        chosen.retainAll(others.mapTo(TreeSet()) { it.id })
        val now = r.speaking ?: r.air()
        val there = now != null && now.camp != null && now.camp !== r.here // in another tribe
        val voice = now?.item?.takeIf { !there && !r.ours(now) }
        val who = voice?.author ?: 0
        for (p in others) {
            val awake = p.awake(r.now())
            val s = seat(fire, p.id, r.called(p.id), p.animal, awake)
            s.speaking = p.id == who
            s.unproven = h.unproven(p.id)
            val b = if (prefs.getBoolean("grow", true)) h.bond(p.id) else null
            if (b != null) s.size = b.size
            sign(s, h.waiting(p.id), awake && p.ears, if (awake) r.roads(p.device) else 0, b)
        }
        val alone = others.isEmpty()
        val missed = who != 0 && r.speaking == null
        first.setText(R.string.invite)
        badge.show(if (alone) 0 else h.fresh())
        val title = if (r.recording) getString(R.string.talking)
            else if (voice != null) getString(if (voice.family) R.string.speaks else R.string.speaks_private, r.called(who))
            else if (chosen.isNotEmpty()) getString(R.string.only_for, names(chosen))
            else if (alone) getString(R.string.alone)
            else if (TribePages.many()) r.here.name()
            else getString(R.string.hello)
        val held = h.unproven(chosen)
        val still = !r.recording && !missed // nothing that is more urgent
        val close = r.blueCount()
        val one = if (chosen.size == 1) h.tribe.get(chosen.first()) else null
        val detail = if (still && !r.linked && close > 0) getString(R.string.blue_only, close) // the most important first
            else if (still && !r.linked && !alone && r.blueOn()) getString(R.string.blue_looking)
            else if (there && !r.recording && !r.ours(now))
                getString(if (r.speaking !== now) R.string.speaks_there else if (now.item?.family == true) R.string.speaks else R.string.speaks_private, r.called(now))
            else if (still && abs(r.now() - Keys.wrongClock) < 15 * 60_000) getString(R.string.wrong_clock)
            else if (held.isNotEmpty()) getString(R.string.held_note, names(held))
            else if (still && one != null) people.heard(one)
            else getString(if (r.recording) R.string.release
                else if (alone) R.string.alone_help
                else if (missed) R.string.tap_speaker
                else if (!r.linked) (if (r.near()) R.string.near else R.string.unlinked)
                else if (h.returning()) R.string.coming_back
                else if (chosen.isNotEmpty()) R.string.only_help
                else R.string.tap_face)
        return title to detail
    }

    private fun seat(fire: FireView, person: Int, name: String, kind: Int, awake: Boolean): FireView.Seat {
        val s = FireView.Seat()
        s.id = person.toLong()
        s.name = name
        s.animal = kind
        s.awake = awake
        s.chosen = person in chosen
        fire.seats.add(s)
        return s
    }

    /** The signs above a face: what waits for us from them, whether they listen, and how they can be reached. */
    private fun sign(s: FireView.Seat, waiting: IntArray, ears: Boolean, roads: Int, b: Bond?) {
        val hunger = b?.hunger ?: Bond.FED
        val all = intArrayOf(waiting[0], waiting[1], if (ears) 1 else 0, roads and Roads.BLUE, roads and Roads.WIFI, roads and Roads.NET, if (hunger == Bond.HUNGRY) 1 else 0, if (hunger == Bond.STARVING) 1 else 0)
        val says = resources.getStringArray(R.array.signs)
        val words = arrayListOf(s.name)
        for (k in 0 until Symbol.ALL) {
            s.signs[k] = all[k]
            if (all[k] > 0) words.add(says[k] + (if (k <= Symbol.NOTE) " ${all[k]}" else ""))
        }
        if (b != null) words.add(resources.getStringArray(R.array.sizes)[b.size])
        s.says = words.joinToString(", ")
    }

    /** The button to talk, or the keys. */
    fun hold(yes: Boolean) {
        val r = Radio.on ?: return
        if (!allowed(Manifest.permission.RECORD_AUDIO)) {
            if (yes) ask(Allow.TALK, R.string.why_talk, Manifest.permission.RECORD_AUDIO)
            return
        }
        r.talk(yes, TreeSet(chosen))
        if (!yes) sent()
    }

    override fun dispatchKeyEvent(e: KeyEvent) = volume.turn(e.keyCode, e) || super.dispatchKeyEvent(e)

    /** Are we where voices sound, so that the volume keys are for them? */
    fun sounds() = atFire() || inChat() || playing()

    fun atFire() = fire != null

    fun playing() = photos.playing()

    fun inChat() = chats.isOpen()

    /** After sending anything: did it have a way out? */
    fun sent() {
        val r = Radio.on ?: return
        r.wrote()
        tribes.said()
        if (r.offer(true)) more.offer()
    }

    fun messages(with: Set<Int>) = chats.messages(with)

    fun messages(c: Camp, person: Int) = chats.messages(c, person)

    fun personalMap() = outings.personal(inChat())

    fun recipients(): String = getString(R.string.only_for, if (chosen.isEmpty()) getString(R.string.everybody) else names(chosen))

    public override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val u = if (result == RESULT_OK) data?.data else null
        for (p in pages) p.brought(code, result == RESULT_OK, u)
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) chats.focused()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<String>, granted: IntArray) {
        if (code != Allow.NEAR && code != Allow.SENSOR) { // those look for themselves at what they have got
            if (granted.isEmpty()) return
            if (granted.any { it != PackageManager.PERMISSION_GRANTED }) {
                if (code != Allow.NOTICES) refused(code) // the weekly reminder offers its settings
                return
            }
        }
        for (one in pages) one.granted(code)
        if (code == Allow.TALK) toast(R.string.press_again) // never start recording after a permission dialog
    }

    // ---------------------------------------------------------------- small helpers

    /** Shows a full-bleed screen and keeps "inner" clear of the status bar, buttons and keyboard. */
    @Suppress("DEPRECATION")
    fun show(root: View, inner: View) {
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        val l = inner.paddingLeft
        val t = inner.paddingTop
        val r = inner.paddingRight
        val b = inner.paddingBottom
        val bottomOnly = root !== inner && root !is ScrollView && !inChat()
        root.setOnApplyWindowInsetsListener { _, i ->
            val top = i.systemWindowInsetTop + outings.room() // room for the red bar
            inner.setPadding(l, t + (if (bottomOnly) 0 else top), r, b + i.systemWindowInsetBottom)
            i.replaceSystemWindowInsets(i.systemWindowInsetLeft, top, i.systemWindowInsetRight, i.systemWindowInsetBottom)
        }
        setContentView(root)
        outings.shown()
        root.requestApplyInsets()
    }

    fun page(): LinearLayout {
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        val margin = dp(if (resources.configuration.screenWidthDp < 380) 16 else 28)
        page.setPadding(margin, dp(24), margin, dp(24))
        val root = ScrollView(this)
        root.setBackgroundColor(DEEP)
        root.isFillViewport = true
        root.addView(page, FrameLayout.LayoutParams(FILL, WRAP))
        show(root, page)
        return page
    }

    companion object {
        /** Only our own notifications know this word, so no other app can give us orders. */
        fun pass(c: Context): String {
            val p = Vault.prefs(c)
            val had = p.getString("pass", null) ?: ""
            if (had.isNotEmpty()) return had
            val s = Voices.name(Keys.random(16))
            p.edit().putString("pass", s).commit()
            return s
        }
    }
}
