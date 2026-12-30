package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.TreeSet
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.min

/** The screens: welcome, who are you, the fire, the invitation, the scanner, the messages. */
class MainActivity : Screen() {
    @JvmField val outings = OutingPages(this)
    val updates = Updates(this)
    val take = TakePages(this)
    val tribes = TribePages(this)
    val plugins = PluginPages(this)
    val plans = PlanPages(this)
    val photos = PhotoPages(this)
    private val chats = ChatPages(this)
    val volume = Volume(this)
    private val pages = listOf(plans, outings, photos, chats, tribes, plugins, take, volume) // Back goes to the first that wants it

    // On the fire, while it is there
    private var fire: FireView? = null
    private lateinit var first: Button
    private lateinit var warning: Button
    private lateinit var more: RoundButton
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
    private val asked = TreeSet<Int>()
    var returnChat = false
    private var inviting = false
    private var naming = false
    private var scan: ScanView? = null
    private var animal = 0
    private var entries = 0
    private var relay = RELAY

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys are for the voices, also while nobody speaks
        animal = prefs.getInt("animal", 0)
        photos.clean()
        if (b != null) {
            for (p in pages) p.restore(b)
            b.getIntArray("chosen")?.let { chosen.addAll(it.asIterable()) }
        }
        if (!Vault.any(this)) {
            welcome()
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
            if (r.mode() == Reach.ASK) offer()
            else reach(r.mode())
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
        if (scan != null) welcome()
        super.onPause()
    }

    @Deprecated("The way back on every Android that we know")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (pages.any { it.back() }) return
        if (scan != null || naming) begin()
        else if (inviting) {
            chosen.clear()
            home()
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        for (p in pages) p.end()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 1. welcome, and who are you

    /** From a picture or a map to where we were. */
    fun goBack() {
        if (returnChat && Radio.on != null) messages(chosen)
        else begin()
    }

    /** The first screen: the fire, or the welcome if there is none. */
    fun begin() {
        if (Vault.any(this)) home()
        else welcome()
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
        ended = null
        closeScan()
        leaveInvite()
        fire = null
        speaker = null
        talk = null
        naming = false
    }

    private fun welcome() {
        leaveAll()
        chosen.clear()
        val page = page()
        page.gravity = Gravity.CENTER_VERTICAL
        val mark = ImageView(this)
        mark.setImageResource(R.mipmap.icon)
        val config = resources.configuration
        val compact = config.screenHeightDp < 740 || config.fontScale > 1.15f
        val side = dp(if (compact) 96 else 150)
        val big = LinearLayout.LayoutParams(side, side)
        big.gravity = Gravity.CENTER_HORIZONTAL
        big.setMargins(0, 0, 0, dp(if (compact) 12 else 20))
        page.addView(mark, big)
        page.addView(words(R.string.app_name, 40, true))
        page.addView(words(R.string.hello, 21, false), wide(4))
        page.addView(words(R.string.hello_more, 16, false), wide(10))
        page.addView(button(R.string.join, true) { scan() }, wide(if (compact) 20 else 40))
        page.addView(button(R.string.light, false) { who(null) }, wide(12))
        page.addView(quiet(R.string.personal_map) { personalMap() }, wide(8))
    }

    fun scan() {
        if (allowed(Manifest.permission.CAMERA)) scanner()
        else ask(Allow.SCAN, R.string.why_scan, Manifest.permission.CAMERA)
    }

    /** A name and an animal, and in. With a QR we join a family, without one we start it. */
    fun who(invitation: Keys?) {
        leaveAll()
        naming = true
        val page = page()
        if (Vault.any(this)) page.addView(backArrow())
        page.addView(words(R.string.who, 30, true))
        page.addView(words(R.string.pick, 17, false), wide(4))
        page.addView(animals(), centered())
        val name = field(getString(R.string.your_name), ourName())
        page.addView(name, wide(8))
        val names = tribes.names(page)
        page.addView(button(R.string.enter, true) { if (tribes.named(names) && introduce(name)) enter(invitation, names) }, wide(16))
        if (invitation == null) page.addView(button(R.string.own_relay, false) { askRelay() }, wide(12))
    }

    private fun ourName() = prefs.getString("name", null) ?: ""

    private fun centered(): LinearLayout.LayoutParams {
        val center = LinearLayout.LayoutParams(FILL, WRAP)
        center.gravity = Gravity.CENTER_HORIZONTAL
        center.setMargins(0, dp(20), 0, dp(16))
        return center
    }

    fun animals(): GridLayout {
        val grid = GridLayout(this)
        grid.columnCount = 4
        val names = resources.getStringArray(R.array.animals)
        val cells = List(Animal.COUNT) { ImageView(this) }
        for ((i, v) in cells.withIndex()) {
            v.setImageBitmap(Animal.portrait(dp(68), i))
            v.contentDescription = names[i]
            v.setOnClickListener {
                animal = i
                for ((k, one) in cells.withIndex()) choose(one, k == i)
            }
            choose(v, i == animal)
            val g = GridLayout.LayoutParams()
            g.columnSpec = GridLayout.spec(i % 4, GridLayout.FILL, 1f)
            g.rowSpec = GridLayout.spec(i / 4)
            g.width = 0
            g.height = dp(68)
            g.setMargins(dp(3), dp(3), dp(3), dp(3))
            grid.addView(v, g)
        }
        return grid
    }

    private fun introduce(name: EditText): Boolean {
        val n = Packet.fit(name.text.toString())
        if (n.isEmpty()) {
            name.error = getString(R.string.need_name)
            name.requestFocus()
            return false
        }
        prefs.edit().putString("name", n).putInt("animal", animal).commit()
        return true
    }

    /** Where one writes a server. */
    private fun address(now: String): EditText {
        val f = field("host:port", now)
        f.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        return f
    }

    /** What is written there, or null after saying that it is no server. */
    private fun address(f: EditText): String? {
        val place = f.text.toString().trim { it <= ' ' }
        if (place.matches(Regex(Keys.RELAY))) return place
        toast(R.string.relay_bad)
        return null
    }

    /** The family goes to another server. Only the one who does it has anything to do. */
    private fun move() {
        val r = Radio.on ?: return
        val s = r.hearth.server()
        val f = address(s.now)
        val more = if (s.done) "" else "\n\n" + getString(R.string.moving, s.before)
        AlertDialog.Builder(this).setTitle(R.string.move).setMessage(getString(R.string.move_help) + more).setView(f)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val place = address(f)
                if (place != null && place != r.hearth.server().now) {
                    toast(R.string.up_wait)
                    r.move(place) { ok -> if (!isFinishing) tell(if (ok) R.string.move_ok else R.string.move_bad) }
                }
            }.show()
    }

    private fun askRelay() {
        val f = address(relay)
        AlertDialog.Builder(this).setTitle(R.string.own_relay).setMessage(R.string.relay_help).setView(f)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> address(f)?.let { relay = it } }.show()
    }

    private fun enter(invitation: Keys?, names: Array<EditText?>) {
        val firstFamily = !Vault.any(this)
        tribes.enter(invitation, relay, names)
        home()
        Radio.start(this)
        if (firstFamily && Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS))
            ask(Allow.NOTICES, R.string.why_notices, Manifest.permission.POST_NOTIFICATIONS)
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
        warning = quiet(R.string.missing) { missing() } // only there when something is missing
        warning.background = round(0xFFFFD08A.toInt(), 26)
        warning.setTextColor(INK)
        warning.visibility = View.GONE
        foot.addView(warning, LinearLayout.LayoutParams(FILL, WRAP))
        first = button(R.string.invite, true) { // only there while we are alone or at the door
            Radio.on?.let { r ->
                if (r.hearth.me == 0) tribes.drop(r.here)
                else invite(0)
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
        more = RoundButton(this, RoundButton.MORE)
        more.onChange = Consumer { more() }
        root.addView(more, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP or Gravity.RIGHT))
        below(more, -8)
        tribes.row(root, fire)
        plans.handle(root)
        show(root, foot)
        refresh()
        arrive()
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

    /** Forgets everything on this phone, and begins again. */
    fun startOver() {
        Radio.on?.let { r ->
            for (c in r.camps) c.hearth.forgotten = true
            r.stop()
        }
        Vault.clear(this)
        welcome()
    }

    // ---------------------------------------------------------------- what the radio knows

    /** Paints it. Called whenever anything changes. */
    private fun refresh() {
        val r = Radio.on
        if (r != null && elsewhere(r)) return
        for (p in pages) p.refresh()
        if (r != null) {
            val h = r.hearth
            if ((pendingChat != null || restoreChat) && opened(h)) return
            if (inviting || fire != null || inChat()) knock(r, h)
            if (fire != null) door(h)
            met(r, h)
            if (inviting && r.entries > entries) {
                Toast.makeText(this, getString(R.string.joined, r.entered), Toast.LENGTH_LONG).show()
                home()
                return
            }
        }
        if (r != null && Radio.screen && (inChat() || fire != null) && !r.recording && r.offer(false)) offer()
        fire?.let { drawFire(it, r) }
        if (r != null && r.hearth.me != 0) questions(r, r.hearth)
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
        if (r.hearth.closed) over(r)
        return r.hearth.closed
    }

    /** The conversation that somebody asked for before the radio was there. */
    private fun opened(h: Hearth): Boolean {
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
            seat(fire, 0, ourName(), animal, false)
            getString(R.string.off) to getString(R.string.off_help)
        } else if (r.hearth.me == 0) {
            seat(fire, 0, ourName(), animal, true)
            atTheDoor(r, r.hearth)
        } else atTheFire(fire, r, r.hearth)
        fire.talking = r != null && r.recording
        fire.listening = r?.sounding() == true
        more.show(updates.ready(), getString(R.string.more))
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
            else if (still && one != null) heard(one)
            else getString(if (r.recording) R.string.release
                else if (alone) R.string.alone_help
                else if (missed) R.string.tap_speaker
                else if (!r.linked) (if (r.near()) R.string.near else R.string.unlinked)
                else if (h.returning()) R.string.coming_back
                else if (chosen.isNotEmpty()) R.string.only_help
                else R.string.tap_face)
        return title to detail
    }

    /** Says plainly what is missing and why, and offers one more try. */
    fun missing() {
        AlertDialog.Builder(this).setTitle(R.string.missing_title).setMessage(R.string.missing_help)
            .setNegativeButton(R.string.guard_close, null)
            .setPositiveButton(R.string.retry) { _, _ ->
                Radio.on?.let {
                    it.visible(true) // looks for a connection first
                    val h = it.hearth
                    it.later({ h.retry() }, 1500)
                }
            }.show()
    }

    private var ended: Hearth? = null // the one that this screen says goodbye to

    /** This phone no longer speaks for anybody. */
    private fun over(r: Radio) {
        val h = r.hearth
        if (ended === h) return
        val p = h.tribe.get(h.me)
        if (!TribePages.many()) r.stop()
        leaveAll()
        ended = h
        val page = page()
        if (TribePages.many()) {
            val name = words(R.string.my_tribe, 28, true)
            name.text = r.here.name()
            page.addView(name)
        }
        page.addView(words(if (p != null && p.gone) R.string.expelled else R.string.replaced, 22, true), wide(80))
        page.addView(words(R.string.over_help, 17, false), wide(16))
        page.addView(button(if (TribePages.many()) R.string.leave else R.string.over_clear, true) { tribes.drop(Radio.on?.here) }, wide(32))
    }

    // ---------------------------------------------------------------- questions about people

    private var knocked: AlertDialog? = null // the question about somebody who has scanned our QR
    private var knockedAs = ""               // and what we knew of them when we asked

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
        val help = (if (r.near(p.device)) "" else getString(R.string.knock_passing, p.name) + "\n\n") + getString(R.string.knock_help, h.peers.code(p.device) ?: "…")
        val b = AlertDialog.Builder(this).setCancelable(false)
            .setTitle(getString(if (back) R.string.knock_back else R.string.knock, p.name))
            .setMessage(if (sure) help else getString(R.string.knock_far, p.name))
            .setNegativeButton(R.string.keep_out) { _, _ -> h.letIn(p.device, false) }
        if (sure) b.setPositiveButton(R.string.let_in) { _, _ -> h.letIn(p.device, true) }
        else b.setNeutralButton(R.string.use_blue, null) // see "stay"
        knocked = stay(b.show())
    }

    /** The button in the middle does something, and leaves the question where it was. */
    private fun stay(d: AlertDialog): AlertDialog {
        val blue: Button? = d.getButton(AlertDialog.BUTTON_NEUTRAL)
        blue?.setOnClickListener { reach(MEET) }
        return d
    }

    private var door: AlertDialog? = null // we are at the door, and too far

    private fun door(h: Hearth) {
        val far = h.far()
        door?.let {
            if (it.isShowing) {
                if (far) return
                it.dismiss()
            }
        }
        if (far) door = stay(AlertDialog.Builder(this).setCancelable(false).setTitle(R.string.door).setMessage(R.string.door_far).setNeutralButton(R.string.use_blue, null).show())
    }

    private var meeting: AlertDialog? = null // two phones look for each other
    private var met = 0                      // with this person

    /** Face to face with somebody: with that, a phone in their place can be told to be theirs, and what we two share goes back. */
    fun meet(r: Radio, h: Hearth, p: Tribe.Person) {
        met = p.id
        meeting = stay(AlertDialog.Builder(this).setTitle(R.string.together)
            .setMessage(getString(if (h.unproven(p.id)) R.string.together_them else R.string.together_us, p.name))
            .setNegativeButton(R.string.later, null).setNeutralButton(R.string.use_blue, null).show())
        met(r, h)
    }

    private fun met(r: Radio, h: Hearth) {
        val question = meeting?.takeIf { it.isShowing } ?: return
        val p = h.tribe.get(met)?.takeUnless { it.gone } // perhaps on yet another phone by now
        if (p == null) question.dismiss()
        if (p == null || !r.near(p.device)) return
        question.dismiss()
        asked.add(p.id)
        if (h.unproven(p.id)) isIt(r, h, p)
        else tell(R.string.together_ok)
    }

    private fun isIt(r: Radio, h: Hearth, p: Tribe.Person) {
        AlertDialog.Builder(this).setTitle(getString(if (h.namesake(p)) R.string.namesake else R.string.moved, p.name)).setMessage(getString(R.string.is_it, p.name))
            .setPositiveButton(R.string.it_is) { _, _ -> if (!h.confirm(p.id, true)) meet(r, h, p) } // we have gone apart meanwhile
            .setNegativeButton(R.string.not_sure, null)
            .setNeutralButton(R.string.it_is_not) { _, _ -> h.confirm(p.id, false) }.show()
    }

    private var warnless = 0L // the outing about which we have said that this phone cannot warn

    /** Notifications are off, and somebody is out there. True if this has the screen now. */
    private fun guards(r: Radio, h: Hearth): Boolean {
        if (r.canWarn()) return false
        val late = h.outings.late(true).firstOrNull { it.author != h.me }
        if (late != null) { // the warning itself: here is the only place left to say it
            AlertDialog.Builder(this).setTitle(getString(R.string.late, r.called(late.author))).setMessage(outings.standing(h.outings.walk(late)))
                .setPositiveButton(android.R.string.ok) { _, _ -> outings.map(late) }.show()
            return true
        }
        val out = h.outings.away()
        if (out == null || warnless == out.id) return false
        warnless = out.id
        AlertDialog.Builder(this).setTitle(getString(R.string.is_out, r.called(out.author))).setMessage(R.string.warnless)
            .setNegativeButton(R.string.later, null).setPositiveButton(R.string.warn_on) { _, _ -> noticeSettings() }.show()
        return true
    }

    private fun noticeSettings() = startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    /** The few questions that need a person. In a conversation, only those that cannot wait. */
    private fun questions(r: Radio, h: Hearth) {
        if (fire != null || inChat() && h.doubts().isNotEmpty()) ask(r, h)
        else if (inChat()) {
            asked.clear() // a later phone change needs its own question
            if (!guards(r, h)) updates.ask(h)
        }
    }

    /** One at a time, and never twice in a row. */
    private fun ask(r: Radio, h: Hearth) {
        val talked = h.talked() // first the family hears each other, and then there is time for the rest
        if (talked && !prefs.getBoolean("told", false)) {
            prefs.edit().putBoolean("told", true).apply()
            tell(R.string.memory_help)
            return
        }
        if (guards(r, h) || updates.ask(h)) return
        val doubts = h.doubts()
        asked.retainAll(doubts.mapTo(TreeSet()) { it.id }) // whoever changes phones once more is a new question
        val here = doubts.firstOrNull { r.near(it.device) && asked.add(it.id) }
        if (here != null) { // now that we are together
            isIt(r, h, here)
            return
        }
        val others = h.others()
        if (talked && h.admin() && others.isNotEmpty() && others.none { it.admin } && !prefs.getBoolean("second", false)) {
            prefs.edit().putBoolean("second", true).apply()
            val menu = Menu(this)
            for (p in others) menu.add("👤", p.name) { h.appoint(p.id, true) }
            menu.add("⏰", R.string.later) { }
            menu.show(getString(R.string.second))
        }
    }

    // ---------------------------------------------------------------- the family

    private fun family(r: Radio) {
        val h = r.hearth
        val menu = Menu(this)
        for (p in h.others()) menu.add("👤", r.called(p.id) + (if (p.admin) "  \u2605" else "") + "\n" + heard(p)) { person(r, h, p) }
        if (h.admin()) {
            menu.add("➕", R.string.invite) { invite(0) }
            menu.add("🚚", R.string.move) { move() }
        }
        menu.show(getString(R.string.family))
    }

    /** The last sign of life from their phone. It is not a promise that they are there now. */
    private fun heard(p: Tribe.Person): String = if (p.heard == 0L) getString(R.string.not_heard) else getString(R.string.heard,
        DateUtils.getRelativeTimeSpanString(p.heard, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE))

    private fun person(r: Radio, h: Hearth, p: Tribe.Person) {
        val menu = Menu(this)
        menu.add("💬", R.string.messages) { messages(setOf(p.id)) }
        menu.add("💾", R.string.take) { take.ask(r.here, p.id) }
        if (h.unproven(p.id) || h.misses(p.id)) menu.add("🤝", R.string.together) { meet(r, h, p) }
        menu.add("🔐", R.string.check) {
            val code = h.peers.code(p.device)
            if (code == null) toast(R.string.not_ready)
            else AlertDialog.Builder(this).setTitle(code).setMessage(R.string.compare).setPositiveButton(android.R.string.ok, null).show()
        }
        if (h.admin()) {
            menu.add("📱", R.string.new_phone) { invite(p.id) }
            menu.add(if (p.admin) "👤" else "⭐", if (p.admin) R.string.admin_off else R.string.admin_on) { h.appoint(p.id, !p.admin) }
            menu.add("🚫", R.string.expel) {
                AlertDialog.Builder(this).setMessage(getString(R.string.expel_sure, p.name))
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.expel) { _, _ -> h.expel(p.id) }.show()
            }
        }
        menu.show()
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
    fun sounds() = fire != null || inChat() || playing()

    fun playing() = photos.playing()

    fun inChat() = chats.isOpen()

    // ---------------------------------------------------------------- the menu of the fire

    /** What the small signs above the faces mean. */
    private fun signs() {
        val all = LinearLayout(this)
        all.orientation = LinearLayout.VERTICAL
        all.setPadding(dp(24), dp(16), dp(24), 0)
        fun note(text: Int, size: Float): TextView {
            val t = plain(getString(text), size)
            t.setPadding(0, 0, 0, dp(10))
            all.addView(t)
            return t
        }
        for ((k, says) in resources.getStringArray(R.array.signs).take(Symbol.ALL).withIndex()) {
            if (k == Symbol.HUNGRY) { // from here on it is no longer about the phones
                val cut = View(this)
                cut.setBackgroundColor(0x33000000)
                val thin = LinearLayout.LayoutParams(FILL, dp(1))
                thin.setMargins(0, dp(16), 0, dp(16))
                all.addView(cut, thin)
                val care = note(R.string.care, 20f)
                care.typeface = Typeface.DEFAULT_BOLD
                care.setTextColor(0xFF1F1B24.toInt())
                note(R.string.care_help, 16f)
            }
            val sign = ImageView(this)
            sign.setImageBitmap(symbol(k))
            val t = plain(says, 16f)
            t.setPadding(dp(14), dp(8), 0, dp(8))
            val line = LinearLayout(this)
            line.gravity = Gravity.CENTER_VERTICAL
            line.addView(sign)
            line.addView(t)
            all.addView(line)
        }
        val grow = CheckBox(this)
        grow.setText(R.string.grow)
        grow.textSize = 16f
        grow.isChecked = prefs.getBoolean("grow", true)
        grow.setOnCheckedChangeListener { _, yes ->
            prefs.edit().putBoolean("grow", yes).apply()
            Radio.on?.let { for (c in it.camps) c.hearth.days.on(yes) }
            refresh()
        }
        all.addView(grow)
        note(R.string.grow_help, 14f)
        val v = ScrollView(this)
        v.addView(all)
        AlertDialog.Builder(this).setTitle(R.string.signs).setView(v).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun symbol(k: Int): Bitmap {
        val half = dp(17).toFloat()
        val b = Bitmap.createBitmap(dp(34), dp(34), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = FireView.CREAM
        c.drawCircle(half, half, half, p)
        p.color = (if (k <= Symbol.NOTE) 0xFFB3261E else 0xFF3A3640).toInt()
        Symbol.draw(c, p, k, half, half, dp(20).toFloat())
        return b
    }

    /** Tries the loudspeaker, the microphone and the codec, one after the other. */
    private fun sound() {
        val r = Radio.on
        if (r == null || r.recording || r.speaking != null) return
        if (!allowed(Manifest.permission.RECORD_AUDIO)) {
            ask(Allow.SOUND, R.string.why_sound, Manifest.permission.RECORD_AUDIO)
            return
        }
        volume.audible()
        val d = AlertDialog.Builder(this).setTitle(R.string.sound).setMessage(getString(R.string.sound_wait)).setCancelable(false).show()
        val a = getSystemService(AudioManager::class.java)
        val volume = "${Build.MODEL} ${Build.VERSION.RELEASE} · volume ${Loud.get(this)}/${Loud.MOST}, phone ${a.getStreamVolume(AudioManager.STREAM_MUSIC)}/${a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}"
        Thread({
            Loud.begin(r)
            val report = try {
                volume + " · " + Voice.check { runOnUiThread { d.setMessage(getString(R.string.sound_say)) } }
            } finally {
                Loud.end(r)
            }
            Log.i("lumbre", report)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    d.dismiss()
                    val t = TextView(this)
                    t.text = getString(R.string.sound_done, report)
                    t.setTextIsSelectable(true)
                    t.setPadding(dp(24), dp(16), dp(24), 0)
                    AlertDialog.Builder(this).setTitle(R.string.sound).setView(t).setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }, "sound").start()
    }

    private fun more() {
        val r = Radio.on
        val inside = r?.takeIf { it.hearth.me != 0 }
        val h = inside?.hearth
        val menu = Menu(this)
        updates.menu(h, menu)
        menu.add("🗺", R.string.personal_map) { personalMap() }
        if (r != null && r.last != null && r.speaking == null && !r.recording) menu.add("🔁", R.string.replay) {
            volume.audible()
            Radio.on?.replay()
        }
        if (inside != null && h != null) {
            if (h.admin()) menu.add("➕", R.string.invite) { invite(0) }
            if (h.others().isNotEmpty()) menu.add("👪", R.string.family) { family(inside) }
            if (TribePages.many()) menu.add("⛺", R.string.this_tribe) { tribes.settings(inside.here) }
            else menu.add("🔌", R.string.plugins) { plugins.page() }
            menu.add("🔥", R.string.add_tribe) { tribes.add() }
        }
        menu.add("📡", R.string.reach) { reachMenu() }
        if (h != null) menu.add("✏\uFE0F", R.string.rename) { rename() }
        menu.add("🔊", R.string.loud) { volume.show() }
        if (inside != null) {
            menu.add("🎧", R.string.sound) { sound() }
            menu.add("❓", R.string.signs) { signs() }
            menu.add("💾", R.string.take) { take.ask(inside.here, 0) }
        }
        menu.add("🔋", R.string.sleep_ok) { asleep() }
        menu.add("🌙", R.string.stop) {
            Radio.on?.stop()
            finish()
        }
        menu.add("ℹ\uFE0F", getString(R.string.channel, Vault.version(this))) { tell(R.string.channel_help) }
        if (!TribePages.many()) menu.add("🚪", R.string.leave) {
            AlertDialog.Builder(this).setMessage(R.string.leave_sure)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave) { _, _ -> startOver() }.show()
        }
        menu.show()
    }

    private var wish = Reach.ASK // what was being chosen when Android asked for permission

    /** What to do without coverage: planes, mountains and blackouts. */
    fun reach(how: Int) {
        val blue = how != Reach.ASK && how != Reach.NEVER
        if (blue && Build.VERSION.SDK_INT < 29) {
            toast(R.string.blue_old)
            return
        }
        wish = how
        val needs = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // older Androids file Bluetooth search under location
        if (blue && !needs.all { allowed(it) }) {
            ask(Allow.BLUE, R.string.why_blue, *needs)
            return
        }
        if (how != ONCE && how != MEET) prefs.edit().putInt("reach", how).commit()
        val r = Radio.on
        val now = how != Reach.AUTO || r == null || !r.linked // with coverage there is no hurry
        val a: BluetoothAdapter? = getSystemService(BluetoothManager::class.java).adapter
        if (blue && now && a != null && !a.isEnabled) startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), Bring.BLUE)
        if (r == null) return
        if (how == ONCE) r.only()
        else if (how == MEET) r.meet()
        else r.openBlue()
        refresh()
    }

    private var offer: AlertDialog? = null

    /** There is no coverage. The person decides once, and does not have to remember anything. */
    private fun offer() {
        if (offer?.isShowing == true) return
        offer = AlertDialog.Builder(this).setTitle(R.string.no_cover).setMessage(R.string.reach_ask)
            .setPositiveButton(R.string.reach_always) { _, _ -> reach(Reach.AUTO) }
            .setNeutralButton(R.string.reach_once) { _, _ -> reach(ONCE) }
            .setNegativeButton(R.string.reach_no, null).show()
    }

    private fun reachMenu() {
        val now = Radio.on?.mode() ?: prefs.getInt("reach", Reach.ASK)
        AlertDialog.Builder(this).setTitle(R.string.reach).setSingleChoiceItems(resources.getStringArray(R.array.reach), now) { d, i ->
            d.dismiss()
            reach(i)
        }.show()
    }

    /** After sending anything: did it have a way out? */
    fun sent() {
        val r = Radio.on ?: return
        r.wrote()
        tribes.said()
        if (r.offer(true)) offer()
    }

    private fun rename() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), 0)
        box.setBackgroundColor(DEEP)
        val f = field(getString(R.string.your_name), ourName())
        val arrow = RoundButton.Back(this, null)
        box.addView(arrow, LinearLayout.LayoutParams(dp(48), dp(48)))
        box.addView(animals(), centered())
        box.addView(f, wide(0))
        box.addView(View(this), wide(16))
        val scroll = ScrollView(this)
        scroll.addView(box)
        val dialog = AlertDialog.Builder(this).setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val r = Radio.on
                if (introduce(f) && r != null) {
                    for (c in r.camps) {
                        c.hearth.name = ourName()
                        c.hearth.animal = animal
                        r.later({ c.hearth.hello() }, 0)
                    }
                    refresh()
                }
            }.show()
        arrow.setOnClickListener { dialog.cancel() }
    }

    fun messages(with: Set<Int>) = chats.messages(with)

    fun messages(c: Camp, person: Int) = chats.messages(c, person)

    fun personalMap() = outings.personal(inChat())

    fun recipients(): String = getString(R.string.only_for, if (chosen.isEmpty()) getString(R.string.everybody) else names(chosen))

    public override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val u = if (result == RESULT_OK) data?.data else null
        for (p in pages) p.brought(code, result == RESULT_OK, u)
        if (code == Bring.BLUE) Radio.on?.openBlue() // it is on, or not
        if (code == Bring.CODE && u != null) away { // a photo of the invitation, taken with any camera
            val raw = Pictures.invitation(Pictures.fromGallery(this, u))
            val k = Keys.fromBytes(raw)
            Runnable { if (k != null) scanned(k) else tell(if (Keys.ours(raw)) R.string.scan_old else R.string.scan_none) }
        }
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) chats.focused()
    }

    // ---------------------------------------------------------------- 3. the invitation

    /** A QR for somebody new (0), or to give a person their place back on another phone. It works once, for ten minutes. */
    private fun invite(person: Int) {
        val r = Radio.on ?: return
        val h = r.hearth
        if (!h.admin()) return
        leaveAll()
        inviting = true
        entries = r.entries
        val open = h.passing && person == 0
        window.addFlags((if (open) 0 else WindowManager.LayoutParams.FLAG_SECURE) or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val sharp = BitmapDrawable(resources, code(Qr.draw(r.invitation(person))))
        sharp.isFilterBitmap = false
        val v = ImageView(this)
        v.setImageDrawable(sharp)
        v.contentDescription = getString(R.string.invite_title)
        val side = min(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) - dp(56)
        val square = LinearLayout.LayoutParams(side, side)
        square.gravity = Gravity.CENTER_HORIZONTAL
        square.setMargins(0, dp(24), 0, dp(24))

        val page = page()
        page.addView(backArrow())
        val title = words(R.string.invite_title, 28, true)
        if (person != 0) title.text = getString(R.string.back_title, r.called(person))
        page.addView(title)
        page.addView(v, square)
        page.addView(words(if (person != 0) R.string.back_help else if (h.passing) R.string.passing_help else R.string.invite_help, 17, false))
        page.addView(button(R.string.done, true) { home() }, wide(24))
    }

    /** One point for each square, with the white border that scanners need. */
    private fun code(m: Array<BooleanArray>): Bitmap {
        val n = Qr.N + 8
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        for (y in 0 until Qr.N) for (x in 0 until Qr.N) if (m[y][x]) b.setPixel(x + 4, y + 4, Color.BLACK)
        return b
    }

    private fun leaveInvite() {
        inviting = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---------------------------------------------------------------- 4. the scanner

    private fun scanner() {
        val view = ScanView(this) { scanned(it) }
        scan = view
        val hint = words(R.string.scan_help, 18, false)
        hint.setPadding(0, 0, 0, dp(12))
        view.onOld = Runnable { hint.setText(R.string.scan_old) }
        view.onSlow = Runnable { hint.text = getString(R.string.scan_slow, view.looks) }
        val foot = LinearLayout(this)
        foot.orientation = LinearLayout.VERTICAL
        foot.setBackgroundColor(0xCC17405A.toInt())
        foot.setPadding(dp(24), dp(16), dp(24), dp(16))
        foot.addView(hint)
        foot.addView(button(R.string.scan_photo, false) { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), Bring.CODE) })
        val root = FrameLayout(this)
        root.addView(view, FrameLayout.LayoutParams(FILL, FILL))
        root.addView(foot, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        overlayArrow(root)
        show(root, foot)
    }

    /** The camera has read an invitation. */
    fun scanned(k: Keys) {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (TribePages.inside(k)) {
            home()
            tell(R.string.same_tribe)
        } else if (!k.returning() || Vault.any(this)) who(k)
        else enter(k, arrayOfNulls(2))
    }

    private fun closeScan() {
        scan?.close()
        scan = null
    }

    // ---------------------------------------------------------------- what Android has to allow

    /** Something in Android keeps messages from arriving. We say it once a week, until it is right or they say no more. */
    private fun arrive() {
        val r = Radio.on
        val asked = prefs.getLong("asked.sleep", 0)
        val now = System.currentTimeMillis()
        if (asked == 0L) prefs.edit().putLong("asked.sleep", now - 6 * Keys.DAY).apply() // tomorrow, not on the first day
        if (r == null || r.hearth.me == 0 || r.recording || asked == 0L || now - asked < 7 * Keys.DAY) return
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            prefs.edit().putLong("asked.sleep", now).apply()
            AlertDialog.Builder(this).setMessage(R.string.notices_off).setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.allow) { _, _ -> noticeSettings() }.show()
        } else if (!sleepless()) asleep()
    }

    private fun sleepless() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    /** Android's own question does not say what it is for. So we say it before. */
    private fun asleep() {
        if (sleepless()) {
            tell(R.string.sleep_done)
            return
        }
        prefs.edit().putLong("asked.sleep", System.currentTimeMillis()).apply()
        AlertDialog.Builder(this).setTitle(R.string.sleep_title).setMessage(R.string.battery_help).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.allow) { _, _ -> startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }.show()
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
        when (code) {
            Allow.SCAN -> scanner()
            Allow.TALK -> toast(R.string.press_again) // never start recording after a permission dialog
            Allow.BLUE -> reach(wish)
            Allow.SOUND -> sound()
        }
    }

    private fun refused(code: Int) {
        val why = when (code) {
            Allow.SCAN -> R.string.why_scan
            Allow.BLUE -> R.string.blue_denied
            Allow.CAMERA -> R.string.why_camera
            Allow.PLACE -> R.string.need_place
            else -> R.string.need_mic
        }
        AlertDialog.Builder(this).setMessage(why).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.app_settings) { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }.show()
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

    private fun choose(v: ImageView, yes: Boolean) {
        v.background = round(if (yes) 0x59F99A2E else 0, 20)
        v.isSelected = yes
    }

    companion object {
        /** A public test relay, so the app works on first launch. Any MQTT server can replace it. */
        private val RELAY = Server.OURS.last()
        const val ONCE = -1 // ways to be reached that are not kept
        private const val MEET = -2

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
