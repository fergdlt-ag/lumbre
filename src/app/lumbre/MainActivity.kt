package app.lumbre

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.style.BackgroundColorSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Date
import java.util.TreeSet
import java.util.UUID
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The screens: welcome, who are you, the fire, the invitation, the scanner, the messages. */
class MainActivity : Activity() {
    val waypoint = Waypoint(this)
    @JvmField val outings = OutingPages(this)
    val updates = Updates(this)
    val take = TakePages(this)
    val tribes = TribePages(this)
    val plugins = PluginPages(this)
    private val plans = PlanPages(this)
    lateinit var prefs: SharedPreferences

    // On the fire, while it is there
    private var fire: FireView? = null
    private lateinit var first: Button
    private lateinit var warning: Button
    private lateinit var more: RoundButton
    private lateinit var badge: RoundButton.Badge
    private lateinit var inbox: View

    // Under the ear and the microphone, and above the conversation
    private var speaker: RoundButton? = null
    private var mic: RoundButton? = null
    private var hears: TextView? = null
    private var says: TextView? = null
    private var note: TextView? = null

    // In a conversation, while it is there
    private var chat: LinearLayout? = null
    private lateinit var chatScroll: ScrollView
    private lateinit var find: EditText
    private var backdrop: FireView? = null
    private var faces: LinearLayout? = null
    private var around = ""                   // the faces that are drawn
    private var along = 0                     // how far that row was moved
    private var write: EditText? = null
    private var swap = {}                     // microphone or "send", whichever makes sense now
    private var camp = 0                      // the tribe of the open conversation
    private val drafts = HashMap<String, String>() // begun and not sent, one for each conversation
    private var drawn = ""
    private var search = ""
    private var shown = 0

    // What to open as soon as the radio is there
    private var pendingChat: Long? = null
    private var pendingCamp = -1
    private var pendingThings = false         // the page of the things at home
    private var pendingPlans = false          // the drawer, once the conversation is there
    private var restoreChat = false

    val chosen: MutableSet<Int> = TreeSet()   // who hears us; nobody named means everybody
    var circle = 0L                           // the open conversation
        private set
    private val asked = TreeSet<Int>()
    var viewing = false
    var returnChat = false
    private var inviting = false
    private var naming = false
    private var scan: ScanView? = null
    private var camera: CameraView? = null
    private var film: File? = null // the video that is being taken or looked at. It goes with the screen
    private var player: MediaPlayer? = null
    private var animal = 0
    private var entries = 0
    private var relay = RELAY

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys are for the voices, also while nobody speaks
        prefs = Vault.prefs(this)
        animal = prefs.getInt("animal", 0)
        clean()
        if (b != null) {
            waypoint.restore(b)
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
        waypoint.save(b)
        b.putIntArray("chosen", chosen.toIntArray())
        b.putBoolean("chat", chat != null || viewing && returnChat || restoreChat)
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
        outings.resume()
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
        outings.pause()
        keys.forget()
        byKeys = false
        Radio.screen = false
        Radio.reading = ""
        Radio.watcher = null
        Radio.on?.let {
            it.talk(false, chosen)
            it.visible(false)
        }
        if (scan != null) welcome()
        if (camera != null || player != null) returnFromMedia() // let go of the camera and the sound
        super.onPause()
    }

    @Deprecated("The way back on every Android that we know")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (plans.isOpen()) plans.close()
        else if (scan != null || naming || tribes.mapped() || plugins.isOpen()) begin()
        else if (viewing) returnFromMedia()
        else if (inviting || chat != null) {
            chosen.clear() // at the fire we speak to everybody
            home()
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        film?.delete()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 1. welcome, and who are you

    private fun returnFromMedia() {
        if (returnChat && Radio.on != null) messages(chosen)
        else begin()
    }

    private fun begin() {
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
        backdrop = null
        write?.let { drafts[place()] = it.text.toString() }
        write = null
        swap = {}
        hears = null
        says = null
        note = null
        faces = null
        Radio.reading = ""
        outings.leave()
        tribes.leave()
        plans.leave()
        plugins.leave()
        ended = null
        around = ""
        closeScan()
        camera?.close()
        camera = null
        film?.delete()
        film = null
        player?.let {
            it.release()
            Loud.end(applicationContext)
        }
        player = null
        viewing = false
        leaveInvite()
        fire = null
        chat = null
        speaker = null
        mic = null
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

    /** Whoever holds the phone for a moment should not begin to count for its owner. */
    @Suppress("DEPRECATION")
    fun prove() {
        val i: Intent? = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(getString(R.string.talk_count), getString(R.string.talk_prove))
        if (i == null) tribes.count(true) // this phone has no lock
        else startActivityForResult(i, 6)
    }

    fun scan() {
        if (allowed(Manifest.permission.CAMERA)) scanner()
        else ask(2, R.string.why_scan, Manifest.permission.CAMERA)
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
            v.setImageBitmap(portrait(i))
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
            ask(1, R.string.why_notices, Manifest.permission.POST_NOTIFICATIONS)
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

    private fun microphone(): RoundButton {
        val m = RoundButton(this, RoundButton.TALK)
        m.onChange = Consumer { hold(it) }
        return m
    }

    fun small(text: Int): TextView {
        val t = words(text, 14, false)
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the button above says it
        return t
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
        val talk = microphone()
        val letters = RoundButton(this, RoundButton.CHAT)
        letters.show(false, getString(R.string.messages))
        letters.onChange = Consumer { messages(chosen) }
        badge = RoundButton.Badge(this)
        val corner = FrameLayout(this)
        corner.addView(letters, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
        corner.addView(badge, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.RIGHT))
        val underEar = small(R.string.resting)
        val underTalk = small(R.string.hold)
        inbox = under(corner, 84, small(R.string.messages))
        val bar = LinearLayout(this)
        bar.gravity = Gravity.BOTTOM
        bar.addView(under(ear, 84, underEar), LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(under(talk, 136, underTalk), LinearLayout.LayoutParams(0, WRAP, 1.5f))
        bar.addView(inbox, LinearLayout.LayoutParams(0, WRAP, 1f))
        speaker = ear
        hears = underEar
        mic = talk
        says = underTalk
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

    private fun partners(h: Hearth, i: Item): Set<Int> = if (i.family) emptySet() else i.list.filterTo(TreeSet()) { it != h.me }

    private fun icon(name: String) = ICONS.firstOrNull { name.startsWith(getString(it.first).split("%")[0]) }?.second ?: "👤"

    fun menu(title: Int, items: Map<String, Runnable>) = menu(if (title == 0) null else getString(title), items)

    fun menu(title: String?, items: Map<String, Runnable>) {
        val names = items.keys.toTypedArray()
        val rows = object : ArrayAdapter<String>(this, 0, names) {
            override fun getView(i: Int, old: View?, parent: ViewGroup): View = row(names[i], parent)
        }
        val d = AlertDialog.Builder(this).setAdapter(rows) { _, i -> items.getValue(names[i]).run() }
        if (title != null) d.setTitle(title)
        d.show()
    }

    /** One line of a menu: a small picture says it faster than words. */
    private fun row(name: String, parent: ViewGroup): View {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(56)
        row.setPadding(dp(20), dp(6), dp(20), dp(6))
        val text = TextView(this)
        text.text = name
        text.textSize = 17f
        text.setTextColor((View.inflate(parent.context, android.R.layout.simple_list_item_1, null) as TextView).textColors)
        val sign = TextView(this)
        sign.text = icon(name)
        sign.textSize = 24f
        sign.gravity = Gravity.CENTER
        sign.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        sign.setTextColor(text.textColors)
        row.addView(sign, LinearLayout.LayoutParams(dp(36), WRAP))
        val rest = LinearLayout.LayoutParams(0, WRAP, 1f)
        rest.setMargins(dp(16), 0, 0, 0)
        row.addView(text, rest)
        return row
    }

    private fun open(h: Hearth, circle: Long) {
        if (circle == 0L) {
            messages(emptySet())
            return
        }
        val i = h.circles().firstOrNull { it.circle() == circle }
        val who = if (i != null) partners(h, i) else h.tasks.people(circle)
        if (i != null || who.isNotEmpty()) messages(who)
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
        outings.refresh()
        tribes.refresh()
        plans.refresh()
        plugins.refresh()
        if (r != null) {
            val h = r.hearth
            if ((pendingChat != null || restoreChat) && opened(h)) return
            if (inviting || fire != null || chat != null) knock(r, h)
            if (fire != null) door(h)
            met(r, h)
            if (inviting && r.entries > entries) {
                Toast.makeText(this, getString(R.string.joined, r.entered), Toast.LENGTH_LONG).show()
                home()
                return
            }
        }
        drawControls(r)
        if (chat != null) {
            if (r == null || r.hearth.me == 0 || r.hearth.others().isEmpty() || chosen.any { r.hearth.tribe.get(it)?.gone != false }) {
                home()
                return
            }
            drawTalk(r, r.hearth)
        }
        if (r != null && Radio.screen && (chat != null || fire != null) && !r.recording && r.offer(false)) offer()
        fire?.let { drawFire(it, r) }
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
        else open(h, target)
        if (pendingPlans && chat != null) plans.open()
        pendingPlans = false
        return chat != null
    }

    private fun audible(r: Radio?) = r != null && r.listening && r.here.audible()

    /** The ear and the microphone. */
    private fun drawControls(r: Radio?) {
        val ears = audible(r)
        speaker?.show(ears, getString(if (ears) R.string.rest else R.string.listen))
        hears?.text = if (TribePages.many()) tribes.hears() else getString(if (ears) R.string.listening else R.string.resting)
        val mic = mic ?: return
        val talk = r != null && r.recording
        val to = if (chosen.isNotEmpty()) getString(R.string.hold_to, names(chosen))
            else if (r != null && TribePages.many()) getString(R.string.hold_tribe, r.here.name()) else getString(R.string.hold)
        mic.show(talk, if (talk) getString(R.string.talking) else to)
        swap()
        val voice = r?.speaking
        val now = if (voice == null || r.ours(voice)) null else voice.item
        says?.text = if (talk) getString(R.string.release)
            else if (chat != null && now != null) getString(if (now.family) R.string.speaks else R.string.speaks_private, r!!.called(voice!!)) else to
    }

    /** The open conversation, and the line above it that says what is not as usual. */
    private fun drawTalk(r: Radio, h: Hearth) {
        backdrop?.let {
            it.listening = audible(r)
            it.invalidate()
        }
        drawChat()
        drawFaces(r, h)
        val alone = if (chosen.size == 1) h.tribe.get(chosen.first()) else null
        val apart = alone?.takeIf { h.unproven(it.id) || h.misses(it.id) } // something waits until we meet
        val cut = !r.linked && !r.near()
        val lines = ArrayList<String>()
        if (chosen.isNotEmpty()) {
            val held = unproven(h, chosen)
            lines.add(if (held.isNotEmpty()) getString(R.string.held_note, names(held)) else getString(if (apart != null) R.string.back_note else R.string.only_you, names(chosen)))
        }
        if (apart != null) lines.add(getString(R.string.together_now))
        if (cut) lines.add(if (r.blueCount() > 0) getString(R.string.blue_only, r.blueCount())
            else getString(if (r.blocked()) R.string.blue_enable else if (r.blueOn()) R.string.blue_looking else R.string.unlinked))
        note?.let {
            it.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
            it.text = lines.joinToString("\n")
            it.setOnClickListener(if (apart != null) View.OnClickListener { meet(r, h, apart) }
                else if (cut && r.blocked()) View.OnClickListener { reach(if (r.mode() == Reach.ASK) ONCE else r.mode()) } else null)
        }
        if (h.doubts().isEmpty()) {
            asked.clear() // a later phone change needs its own question
            if (!guards(r, h)) updates.ask(h)
        } else ask(r, h)
    }

    private fun drawFire(fire: FireView, r: Radio?) {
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
        fire.listening = audible(r)
        more.show(updates.ready(), getString(R.string.more))
        val lost = h?.missing() ?: 0
        warning.visibility = if (lost > 0) View.VISIBLE else View.GONE
        warning.text = "\u26a0  " + getString(R.string.missing, lost)
        fire.show(title, detail)
        if (r != null && r.hearth.me != 0) ask(r, r.hearth)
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
        sign(seat(fire, h.me, h.name, h.animal, true), IntArray(2), audible(r), ours, null)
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
        val held = unproven(h, chosen)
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
    private fun missing() {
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
    private fun meet(r: Radio, h: Hearth, p: Tribe.Person) {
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

    /** Of these people, those we have not said to be themselves. Nothing private goes to them. */
    private fun unproven(h: Hearth, people: Iterable<Int>): Set<Int> = people.filterTo(TreeSet()) { h.unproven(it) }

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

    /** The few questions that need a person. One at a time, and never twice in a row. */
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
            val items = LinkedHashMap<String, Runnable>()
            for (p in others) items[p.name] = Runnable { h.appoint(p.id, true) }
            items[getString(R.string.later)] = Runnable { }
            menu(R.string.second, items)
        }
    }

    // ---------------------------------------------------------------- the family

    private fun family(r: Radio) {
        val h = r.hearth
        val items = LinkedHashMap<String, Runnable>()
        for (p in h.others()) items[r.called(p.id) + (if (p.admin) "  \u2605" else "") + "\n" + heard(p)] = Runnable { person(r, h, p) }
        if (h.admin()) {
            items[getString(R.string.invite)] = Runnable { invite(0) }
            items[getString(R.string.move)] = Runnable { move() }
        }
        menu(R.string.family, items)
    }

    /** The last sign of life from their phone. It is not a promise that they are there now. */
    private fun heard(p: Tribe.Person): String = if (p.heard == 0L) getString(R.string.not_heard) else getString(R.string.heard,
        DateUtils.getRelativeTimeSpanString(p.heard, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE))

    private fun person(r: Radio, h: Hearth, p: Tribe.Person) {
        val items = LinkedHashMap<String, Runnable>()
        items[getString(R.string.messages)] = Runnable { messages(setOf(p.id)) }
        items[getString(R.string.take)] = Runnable { take.ask(r.here, p.id) }
        if (h.unproven(p.id) || h.misses(p.id)) items[getString(R.string.together)] = Runnable { meet(r, h, p) }
        items[getString(R.string.check)] = Runnable {
            val code = h.peers.code(p.device)
            if (code == null) toast(R.string.not_ready)
            else AlertDialog.Builder(this).setTitle(code).setMessage(R.string.compare).setPositiveButton(android.R.string.ok, null).show()
        }
        if (h.admin()) {
            items[getString(R.string.new_phone)] = Runnable { invite(p.id) }
            items[getString(if (p.admin) R.string.admin_off else R.string.admin_on)] = Runnable { h.appoint(p.id, !p.admin) }
            items[getString(R.string.expel)] = Runnable {
                AlertDialog.Builder(this).setMessage(getString(R.string.expel_sure, p.name))
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.expel) { _, _ -> h.expel(p.id) }.show()
            }
        }
        menu(0, items)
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

    // ---------------------------------------------------------------- the volume, and talking with its keys

    /** Whoever taps play wants to hear something. */
    private fun audible() {
        if (Loud.get(this) == 0) loud()
    }

    private var knob: AlertDialog? = null
    private lateinit var level: SeekBar // on it

    /** The volume of Lumbre, which is not that of the phone. */
    private fun loud() {
        if (knob != null) return
        level = SeekBar(this)
        level.max = Loud.MOST
        level.progress = Loud.get(this)
        level.setPadding(dp(28), dp(22), dp(28), dp(22))
        level.contentDescription = getString(R.string.loud)
        level.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, finger: Boolean) {
                Loud.set(this@MainActivity, v)
                hide(4000)
            }

            override fun onStartTrackingTouch(s: SeekBar) {}

            override fun onStopTrackingTouch(s: SeekBar) {
                Radio.on?.taste()
            }
        })
        val d = AlertDialog.Builder(this).setTitle(if (Loud.outside(this)) R.string.loud_ears else R.string.loud).setMessage(R.string.keys_help).setView(level).create()
        d.setOnKeyListener { _, code, e -> turn(code, e) }
        d.setOnDismissListener { knob = null }
        knob = d
        d.show()
        hide(6000)
    }

    private val gone = Runnable { knob?.dismiss() }

    private fun hide(ms: Long) {
        level.removeCallbacks(gone)
        level.postDelayed(gone, ms)
    }

    private val keys = Chord()
    private var loudBefore = 0
    private var byKeys = false
    private val late = Runnable { does(keys.late()) }

    /** While Lumbre is on the screen, the volume keys move its own volume. Both held together talk, if we are listening. */
    private fun turn(code: Int, e: KeyEvent): Boolean {
        val up = code == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && code != KeyEvent.KEYCODE_VOLUME_DOWN || fire == null && chat == null && player == null) return false
        if (e.action == KeyEvent.ACTION_DOWN) {
            val again = e.repeatCount > 0
            if (!again) {
                window.decorView.removeCallbacks(late)
                window.decorView.postDelayed(late, Chord.WAIT)
            }
            val what = keys.press(up, again)
            if (what == Chord.NOTHING && !again) loudBefore = Loud.get(this)
            does(what)
        } else if (e.action == KeyEvent.ACTION_UP) does(keys.release(up))
        return true
    }

    private fun does(what: Int) {
        if (what == Chord.LOUDER || what == Chord.SOFTER) {
            Loud.set(this, Loud.get(this) + (if (what == Chord.LOUDER) 1 else -1))
            loud()
            level.progress = Loud.get(this)
        } else if (what == Chord.TALK) {
            Loud.set(this, loudBefore) // the first finger may have moved it
            if (knob != null) {
                level.progress = loudBefore
                level.removeCallbacks(gone) // it stays while we talk: the keys belong to its window
            }
            val r = Radio.on
            if (r == null || r.hearth.me == 0 || player != null) return
            if (!r.listening) {
                toast(R.string.keys_listen)
                return
            }
            byKeys = true
            window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            hold(true)
        } else if (what == Chord.STOP && byKeys) {
            byKeys = false
            hold(false)
            if (knob != null) hide(1000)
        }
    }

    /** The button to talk, or the keys. */
    private fun hold(yes: Boolean) {
        val r = Radio.on ?: return
        if (!allowed(Manifest.permission.RECORD_AUDIO)) {
            if (yes) ask(3, R.string.why_talk, Manifest.permission.RECORD_AUDIO)
            return
        }
        r.talk(yes, TreeSet(chosen))
        if (!yes) sent()
    }

    override fun dispatchKeyEvent(e: KeyEvent) = turn(e.keyCode, e) || super.dispatchKeyEvent(e)

    // ---------------------------------------------------------------- the menu of the fire

    private fun plain(text: CharSequence, size: Float): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size
        return t
    }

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
            ask(9, R.string.why_sound, Manifest.permission.RECORD_AUDIO)
            return
        }
        audible()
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
        val items = LinkedHashMap<String, Runnable>()
        updates.menu(h, items)
        items[getString(R.string.personal_map)] = Runnable { personalMap() }
        if (r != null && r.last != null && r.speaking == null && !r.recording) items[getString(R.string.replay)] = Runnable {
            audible()
            Radio.on?.replay()
        }
        if (inside != null && h != null) {
            if (h.admin()) items[getString(R.string.invite)] = Runnable { invite(0) }
            if (h.others().isNotEmpty()) items[getString(R.string.family)] = Runnable { family(inside) }
            if (TribePages.many()) items[getString(R.string.this_tribe)] = Runnable { tribes.settings(inside.here) }
            else items[getString(R.string.plugins)] = Runnable { plugins.page() }
            items[getString(R.string.add_tribe)] = Runnable { tribes.add() }
        }
        items[getString(R.string.reach)] = Runnable { reachMenu() }
        if (h != null) items[getString(R.string.rename)] = Runnable { rename() }
        items[getString(R.string.loud)] = Runnable { loud() }
        if (inside != null) {
            items[getString(R.string.sound)] = Runnable { sound() }
            items[getString(R.string.signs)] = Runnable { signs() }
            items[getString(R.string.take)] = Runnable { take.ask(inside.here, 0) }
        }
        items[getString(R.string.sleep_ok)] = Runnable { asleep() }
        items[getString(R.string.stop)] = Runnable {
            Radio.on?.stop()
            finish()
        }
        items[getString(R.string.channel, Vault.version(this))] = Runnable { tell(R.string.channel_help) }
        if (!TribePages.many()) items[getString(R.string.leave)] = Runnable {
            AlertDialog.Builder(this).setMessage(R.string.leave_sure)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave) { _, _ -> startOver() }.show()
        }
        menu(0, items)
    }

    private var wish = Reach.ASK // what was being chosen when Android asked for permission

    /** What to do without coverage: planes, mountains and blackouts. */
    private fun reach(how: Int) {
        val blue = how != Reach.ASK && how != Reach.NEVER
        if (blue && Build.VERSION.SDK_INT < 29) {
            toast(R.string.blue_old)
            return
        }
        wish = how
        val needs = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // older Androids file Bluetooth search under location
        if (blue && !needs.all { allowed(it) }) {
            ask(4, R.string.why_blue, *needs)
            return
        }
        if (how != ONCE && how != MEET) prefs.edit().putInt("reach", how).commit()
        val r = Radio.on
        val now = how != Reach.AUTO || r == null || !r.linked // with coverage there is no hurry
        val a: BluetoothAdapter? = getSystemService(BluetoothManager::class.java).adapter
        if (blue && now && a != null && !a.isEnabled) startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 3)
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

    // ---------------------------------------------------------------- 5. the messages

    fun messages(with: Set<Int>) {
        val r = Radio.on ?: return
        val people = TreeSet(with)
        leaveAll()
        camp = r.here.id
        chosen.clear()
        chosen.addAll(people)
        circle = r.hearth.circle(people)
        search = ""
        shown = 60
        drawn = ""
        val family = people.isEmpty()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor((if (family) 0xB310202C else 0xCC341C3E).toInt()) // another light, so that nobody mistakes one for the other
        root.setPadding(dp(8), dp(8), dp(8), dp(4))
        find = field(getString(R.string.search), "")
        find.visibility = View.GONE
        find.addTextChangedListener(watch {
            search = it
            drawChat()
        })
        val top = LinearLayout(this)
        val start = LinearLayout.LayoutParams(dp(48), dp(48))
        start.setMargins(0, dp(9), dp(4), 0)
        top.addView(backArrow(), start)
        val faces = LinearLayout(this)
        this.faces = faces
        val row = HorizontalScrollView(this)
        row.isHorizontalScrollBarEnabled = false
        row.addView(faces)
        row.setOnScrollChangeListener { _, x, _, _, _ -> along = x }
        top.addView(row, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(top)
        root.addView(outings.strip(), wide(4))
        val note = words(R.string.unlinked, 15, false)
        this.note = note
        note.setPadding(dp(8), dp(4), dp(8), 0)
        root.addView(note)
        root.addView(find, wide(8))

        val chat = LinearLayout(this)
        this.chat = chat
        chat.orientation = LinearLayout.VERTICAL
        chat.gravity = Gravity.BOTTOM
        chatScroll = ScrollView(this)
        chatScroll.isFillViewport = true
        chatScroll.addView(chat, FrameLayout.LayoutParams(FILL, WRAP))
        root.addView(chatScroll, LinearLayout.LayoutParams(FILL, 0, 1f))

        val bar = writing(people)
        root.addView(bar)
        val says = small(R.string.hold)
        this.says = says
        says.gravity = Gravity.END
        says.setPadding(dp(8), 0, dp(8), dp(4))
        root.addView(says)
        val layers = FrameLayout(this)
        val behind = FireView(this)
        backdrop = behind
        behind.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layers.addView(behind, FrameLayout.LayoutParams(FILL, FILL))
        layers.addView(root, FrameLayout.LayoutParams(FILL, FILL))
        plans.handle(layers, circle, people)
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            behind.foot = min(layers.height / 2, dp(196))
            behind.invalidate()
        }
        show(layers, root)
        refresh()
    }

    /** Where one writes, with the plus on one side, and on the other the microphone until there is something to send. */
    private fun writing(people: Set<Int>): View {
        val family = people.isEmpty()
        val line = field(if (family) getString(R.string.write) else getString(R.string.write_to, names(people)), "")
        line.isSingleLine = false
        line.maxLines = 4
        line.setTextColor(FireView.CREAM)
        line.setHintTextColor(0xFFDCCFBE.toInt())
        line.background = round((if (family) 0xFF1B3341 else 0xFF2A1933).toInt(), 26)
        line.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        write = line
        val plus = RoundButton(this, RoundButton.PLUS)
        plus.show(false, getString(R.string.plus))
        plus.onChange = Consumer { plus() }
        val send = RoundButton(this, RoundButton.SEND)
        send.show(false, getString(R.string.send))
        send.onChange = Consumer { if (post(line.text.toString())) line.setText("") }
        val voice = microphone()
        mic = voice
        val big = FrameLayout(this)
        big.addView(voice, FrameLayout.LayoutParams(FILL, FILL))
        big.addView(send, FrameLayout.LayoutParams(FILL, FILL))
        swap = {
            val empty = voice.on || line.text.toString().trim { it <= ' ' }.isEmpty() // never from under a finger
            voice.visibility = if (empty) View.VISIBLE else View.INVISIBLE
            send.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        }
        line.addTextChangedListener(watch {
            val asks = Shop.asks(it)
            light(line.text, asks)
            send.show(false, getString(if (asks > 0) R.string.to_list else R.string.send))
            swap()
        })
        line.setText(drafts[place()] ?: "")
        swap()
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        // Leave room to read the draft on a narrow phone, also with larger type.
        val compact = resources.configuration.screenWidthDp < 380 || resources.configuration.fontScale > 1.15f
        val add = dp(if (compact) 48 else 60)
        val talk = dp(if (compact) 72 else 100)
        bar.addView(plus, LinearLayout.LayoutParams(add, add))
        bar.addView(line, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(big, LinearLayout.LayoutParams(talk, talk))
        return bar
    }

    /** A private conversation in another tribe. */
    fun messages(c: Camp, person: Int) {
        val r = Radio.on ?: return
        r.go(c)
        if (r.here === c) messages(setOf(person))
    }

    private fun place() = "$camp $circle"

    private fun personalMap() = outings.personal(chat != null)

    /** Everything that is not words or voice. */
    private fun plus() {
        val items = LinkedHashMap<String, Runnable>()
        items[getString(R.string.camera)] = Runnable { camera() }
        items[getString(R.string.outing)] = Runnable { outings.outing() }
        items[getString(R.string.personal_map)] = Runnable { personalMap() }
        for (text in intArrayOf(R.string.im_ok, R.string.where, R.string.help)) items[getString(text)] = Runnable { post(getString(text)) }
        items[getString(R.string.search)] = Runnable {
            val open = find.visibility == View.VISIBLE
            find.setText("")
            find.visibility = if (open) View.GONE else View.VISIBLE
            if (!open) find.requestFocus()
        }
        menu(0, items)
    }

    /** The conversations: everybody, each person, and the groups that somebody has begun. Always in the same order. */
    private fun drawFaces(r: Radio, h: Hearth) {
        val faces = faces ?: return
        val others = h.others().map { it.id }
        val groups = h.circles().filter { !it.family }.map { partners(h, it) }.filter { it.size > 1 && others.containsAll(it) }.toMutableList()
        if (chosen.size > 1 && chosen !in groups) groups.add(TreeSet(chosen))
        val all = LinkedHashMap<Set<Int>, String>()
        all[emptySet()] = if (TribePages.many()) r.here.name() else getString(R.string.everybody)
        for (id in others) all[setOf(id)] = r.called(id)
        for (g in groups.sortedBy { it.toString() }) all[g] = names(g)
        val animals = all.keys.map { who -> who.map { h.tribe.get(it)?.animal ?: 0 }.toIntArray() }
        val now = all.toString() + animals.joinToString { it.contentToString() }
        if (around != now) {
            around = now
            faces.removeAllViews()
            for ((i, one) in all.entries.withIndex()) {
                val who = one.key
                val here = who == chosen
                val f = Face(this, one.value, animals[i], here) { if (!here) messages(who) }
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

    // ---------------------------------------------------------------- 6. photos and videos

    fun recipients(): String = getString(R.string.only_for, if (chosen.isEmpty()) getString(R.string.everybody) else names(chosen))

    /** Tap for a photo, hold for a video. Nothing is sent before the person has seen it. */
    private fun camera() {
        returnChat = chat != null
        val r = Radio.on
        if (r == null || r.hearth.me == 0) return
        if (!allowed(Manifest.permission.CAMERA) || !allowed(Manifest.permission.RECORD_AUDIO)) {
            ask(5, R.string.why_camera, Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            return
        }
        val to = Readers(tribe(), chosen)
        leaveAll()
        viewing = true
        val cam = CameraView(this)
        camera = cam
        val hint = words(R.string.camera_help, 16, false)
        hint.text = recipients() + "\n" + getString(R.string.camera_help)
        val shutter = RoundButton(this, RoundButton.CAMERA)
        shutter.show(false, getString(R.string.camera))
        shutter.onChange = Consumer { cam.photo { reviewPhoto(it, to) } } // for screen readers
        val finish = {
            shutter.show(false, getString(R.string.camera))
            val f = film
            film = null
            if (f != null) {
                if (cam.done()) reviewFilm(f, to)
                else f.delete()
            }
        }
        cam.onFull = Runnable { finish() }
        val wait = Handler(Looper.getMainLooper())
        var filming = false
        val start = Runnable {
            val f = copy()
            filming = cam.record(f)
            if (filming) film = f
            else f.delete()
            shutter.show(filming, getString(R.string.camera))
        }
        shutter.setOnTouchListener { _, e ->
            val a = e.actionMasked
            if (a == MotionEvent.ACTION_DOWN) wait.postDelayed(start, 350)
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                wait.removeCallbacks(start)
                if (filming) finish()
                else if (a == MotionEvent.ACTION_UP) cam.photo { reviewPhoto(it, to) }
                filming = false
            }
            true
        }
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER
        bar.addView(quiet(R.string.gallery) { gallery() }, LinearLayout.LayoutParams(0, dp(52), 1f))
        bar.addView(shutter, LinearLayout.LayoutParams(dp(110), dp(110)))
        bar.addView(quiet(R.string.flip) { cam.flip() }, LinearLayout.LayoutParams(0, dp(52), 1f))
        val foot = foot()
        foot.setBackgroundColor(0xB317405A.toInt())
        foot.addView(hint)
        foot.addView(bar)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(cam, FrameLayout.LayoutParams(FILL, FILL))
        root.addView(foot, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM))
        overlayArrow(root)
        show(root, foot)
    }

    /** What stands under a picture. */
    private fun foot(): LinearLayout {
        val foot = LinearLayout(this)
        foot.orientation = LinearLayout.VERTICAL
        foot.setPadding(dp(12), dp(12), dp(12), dp(12))
        return foot
    }

    /** A video on its way in. The only files that are ever open, each with a name of its own, and only for a moment. */
    private fun copy() = File(cacheDir, "film-" + UUID.randomUUID() + ".mp4")

    /** No video stays that nobody has sent. */
    private fun clean() {
        cacheDir.listFiles { _, name -> name.startsWith("film") }?.forEach { it.delete() }
    }

    private fun gallery() = startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")), 1)

    public override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val u = if (result == RESULT_OK) data?.data else null
        if (code == Waypoint.SAVE) {
            waypoint.result(u)
            return
        }
        if (code == 3) Radio.on?.openBlue() // Bluetooth is on, or not
        if (code == TakePages.PROOF && result == RESULT_OK) take.proved()
        if (code == 6 && result == RESULT_OK) tribes.count(true)
        if (u == null) return
        when (code) {
            1 -> chosenFrom(u)
            2 -> away { // a photo of the invitation, taken with any camera
                val raw = Pictures.invitation(Pictures.fromGallery(this, u))
                val k = Keys.fromBytes(raw)
                Runnable { if (k != null) scanned(k) else tell(if (Keys.ours(raw)) R.string.scan_old else R.string.scan_none) }
            }
            4 -> outings.open(u)
            TakePages.CODE -> take.into(u)
        }
    }

    /** A photo or a video from the gallery. */
    private fun chosenFrom(u: Uri) {
        val to = Readers(tribe(), chosen)
        if (contentResolver.getType(u)?.startsWith("video/") != true) {
            away {
                val b = Pictures.fromGallery(this, u)
                Runnable { reviewPhoto(b, to) }
            }
            return
        }
        val film = copy()
        away({ film.delete() }) {
            var whole = false
            try {
                Pictures.clean(this, u, film)
                whole = true
                Runnable { reviewFilm(film, to) }
            } catch (e: IOException) {
                Runnable { tell(if (e.message == "too big") R.string.too_big else R.string.bad_film) }
            } finally {
                if (!whole) film.delete()
            }
        }
    }

    /** The tribe where a photo was taken or chosen, and the people in it. Both stay with it until it has gone, whatever is on the screen meanwhile. */
    private class Readers(val tribe: Int, people: Set<Int>) {
        val people: Set<Int> = TreeSet(people)
    }

    /** The one on the screen, also while the radio begins. */
    private fun tribe() = Radio.on?.here?.id ?: prefs.getInt("here", 0)

    private fun reviewPhoto(b: Bitmap, to: Readers) = check(b, to, null) { c ->
        away {
            val jpeg = Pictures.jpeg(b)
            share(c, to, Item.PHOTO, ByteArrayInputStream(jpeg), jpeg.size, b.width, b.height)
        }
    }

    private fun reviewFilm(film: File, to: Readers) = away({ film.delete() }) {
        val d = Pictures.describe(film.path)
        if (d == null || film.length() > Item.MOST) {
            film.delete()
            Runnable { tell(if (d == null) R.string.bad_film else R.string.too_big) }
        } else Runnable { check(d[2] as Bitmap, to, film) { c -> shareFilm(c, to, film, d[0] as Int, d[1] as Int) } }
    }

    /** The open copy loses its name at once: only we still read it, and with the last byte it is gone. */
    private fun shareFilm(c: Camp?, to: Readers, film: File, wide: Int, high: Int) {
        val size = film.length().toInt()
        val from = try {
            FileInputStream(film)
        } catch (e: IOException) {
            tell(R.string.bad_film)
            return
        } finally {
            film.delete()
        }
        away { BufferedInputStream(from, 1 shl 16).use { share(c, to, Item.VIDEO, it, size, wide, high) } }
    }

    private fun share(c: Camp?, to: Readers, kind: Int, from: InputStream, size: Int, wide: Int, high: Int): Runnable? {
        val there = c != null && Radio.on?.camps?.contains(c) == true // we may have left it
        val i = if (c != null && there) c.hearth.share(kind, from, size, wide, high, to.people) else null
        return if (i == null) Runnable { tell(R.string.no_room) } else null
    }

    /** What it looks like and whom it is for, before it goes. If another tribe has come to the screen, it goes nowhere. */
    private fun check(b: Bitmap, to: Readers, of: File?, send: (Camp?) -> Unit) {
        if (to.tribe != tribe()) {
            of?.delete()
            return
        }
        leaveAll()
        film = of
        chosen.clear()
        chosen.addAll(to.people)
        viewing = true
        val foot = foot()
        val who = words(R.string.everybody, 20, true)
        who.text = recipients()
        foot.addView(who)
        foot.addView(button(R.string.send, true) {
            val c = Radio.on?.camp(to.tribe)
            film = null // it goes with the message now, not with the screen
            returnFromMedia()
            send(c)
            sent()
        }, wide(8))
        foot.addView(button(R.string.discard, false) { returnFromMedia() }, wide(8))
        full(b, foot)
    }

    private fun full(b: Bitmap, foot: LinearLayout) {
        val v = ImageView(this)
        v.setImageBitmap(b)
        v.adjustViewBounds = true
        framed(v, foot)
    }

    /** Something large, with the way back above it and what can be done below. */
    private fun framed(v: View, foot: LinearLayout) {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(DEEP)
        root.addView(backArrow())
        root.addView(v, LinearLayout.LayoutParams(FILL, 0, 1f))
        root.addView(foot)
        show(root, root)
    }

    /** One photo or video, as large as the screen. */
    private fun view(i: Item) {
        val h = Radio.on?.hearth ?: return
        val to = TreeSet(chosen)
        away {
            val b = Pictures.show(h, i, 1600)
            Runnable { if (b == null) tell(R.string.bad_film) else view(h, i, b, to) }
        }
    }

    private fun view(h: Hearth, i: Item, b: Bitmap, to: Set<Int>) {
        leaveAll()
        viewing = true
        returnChat = true
        val foot = foot()
        foot.orientation = LinearLayout.HORIZONTAL
        val half = LinearLayout.LayoutParams(0, WRAP, 1f)
        half.setMargins(dp(4), 0, dp(4), 0)
        foot.addView(button(R.string.save, false) {
            if (Build.VERSION.SDK_INT < 29) tell(R.string.save_old)
            else away {
                Pictures.save(this, h, i)
                Runnable { toast(R.string.saved) }
            }
        }, half)
        foot.addView(button(R.string.done, true) { messages(to) }, LinearLayout.LayoutParams(half))
        if (i.kind == Item.PHOTO) full(b, foot)
        else play(h, i, b, foot)
    }

    private fun play(h: Hearth, i: Item, b: Bitmap, foot: LinearLayout) {
        val v = SurfaceView(this)
        val stage = FrameLayout(this)
        val glass = resources.displayMetrics
        val high = min(glass.widthPixels * b.height / b.width, glass.heightPixels * 7 / 10)
        stage.addView(v, FrameLayout.LayoutParams(high * b.width / b.height, high, Gravity.CENTER))
        framed(stage, foot)
        if (player == null) Loud.begin(applicationContext)
        val p = MediaPlayer()
        player = p
        stage.setOnClickListener {
            if (player === p) {
                if (p.isPlaying) p.pause()
                else p.start()
            }
        }
        v.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (player !== p) return
                try {
                    p.setDisplay(holder)
                    p.setDataSource(Pictures.source(h, i))
                    p.setOnPreparedListener { it.start() }
                    p.prepareAsync()
                } catch (e: RuntimeException) {
                    toast(R.string.bad_film)
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, wide: Int, high: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
    }

    private fun weight(bytes: Int) = "${max(1, (bytes / 1048576f).roundToInt())} MB"

    private val painter = Executors.newSingleThreadExecutor()

    /** The picture inside a bubble, or a line that says how it is doing. */
    private fun picture(bubble: LinearLayout, text: TextView, h: Hearth, i: Item) {
        val photo = i.kind == Item.PHOTO
        val name = getString(if (photo) R.string.photo else R.string.video)
        if (!photo && i.time < System.currentTimeMillis() - Voices.KEEP) {
            text.setText(R.string.film_gone)
            return
        }
        if (!i.whole) {
            val here = h.progress(i)
            text.text = (if (h.missing(i)) "\u26a0  " else "") +
                (if (here > 0) "$name  $here %" else if (photo) getString(R.string.photo_coming) else getString(R.string.film_tap, weight(i.size)))
            bubble.setOnClickListener {
                if (h.missing(i)) missing()
                else if (!photo) h.wish(i)
            }
            return
        }
        val v = ImageView(this)
        val wide = dp(220)
        v.scaleType = ImageView.ScaleType.CENTER_CROP
        v.contentDescription = name
        bubble.addView(v, 0, LinearLayout.LayoutParams(wide, if (i.wide > 0) min(dp(300), wide * i.high / i.wide) else wide))
        text.text = if (photo) "" else "\u25b6  $name"
        if (photo) text.visibility = View.GONE
        bubble.setOnClickListener { view(i) }
        val ready = Pictures.SMALL.get(i.id)
        if (ready != null) v.setImageBitmap(ready)
        else painter.execute {
            Pictures.show(h, i, 480)?.let { b ->
                Pictures.SMALL.put(i.id, b)
                runOnUiThread { v.setImageBitmap(b) }
            }
        }
    }

    // ---------------------------------------------------------------- what stands in a conversation

    private fun post(text: String): Boolean {
        val h = Radio.on?.hearth ?: return false
        val to = TreeSet(chosen)
        var says = text
        if (Shop.asks(text) > 0) {
            val list = Shop.asked(text)
            if (Shop.read(list).isEmpty()) { // only the word: let us see the list
                plans.shopping()
                return true
            }
            h.tasks.need(to, list)
            says = Shop.CART + list
        }
        val ok = h.write(says, to)
        if (ok) sent()
        return ok
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) drawChat()
    }

    private fun drawChat() {
        val r = Radio.on ?: return
        val chat = chat ?: return
        val h = r.hearth
        if (Radio.screen && hasWindowFocus() && !getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            h.read(circle)
            Radio.reading = Radio.place(r.here, circle)
            getSystemService(NotificationManager::class.java).cancel(Radio.reading, 2)
        }
        outings.drawStrip(h)
        val all = h.circle(circle, search).filter { it.kind != Item.VOICE || it.length == 0 || it.length >= 5 } // without the button touched by mistake
        val some = all.takeLast(shown)
        val now = "${all.size} $shown $search " + some.joinToString(" ") { state(h, it) }
        if (drawn == now) return // nothing new to draw
        drawn = now
        chat.removeAllViews()
        if (all.isEmpty()) chat.addView(words(if (search.isNotEmpty()) R.string.not_found else if (circle == 0L) R.string.no_notes else R.string.no_private, 17, false), wide(40))
        if (some.size < all.size) chat.addView(quiet(R.string.earlier) {
            shown += 200
            drawChat()
        }, wide(8))
        val clock = DateFormat.getTimeFormat(this)
        var before = ""
        for (i in some) {
            val day = if (DateUtils.isToday(i.time)) getString(R.string.today) else DateUtils.formatDateTime(this, i.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
            if (day != before) {
                val line = words(R.string.today, 14, false)
                line.text = day
                chat.addView(line, wide(12))
            }
            before = day
            chat.addView(bubble(r, i, clock.format(Date(i.time))), wide(8))
        }
        if (shown == 60) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Everything that changes how a message looks. */
    private fun state(h: Hearth, i: Item): String {
        val s = "${i.id} ${i.kind} ${i.reached.size} ${i.length} ${i.unsure} ${i.guest} ${mineHeld(h, i)} ${h.missing(i)} ${if (i.media()) h.progress(i) else 0}"
        if (i.kind != Item.OUTING) return s
        val w = h.outings.walk(i)
        return "$s ${outings.standing(w)} ${w.guards} ${w.points.size} ${w.plan != null}"
    }

    private fun mineHeld(h: Hearth, i: Item) = i.author == h.me && !i.family && unproven(h, i.list.asIterable()).isNotEmpty()

    /** Who has it, of those whom it is for. */
    private fun reached(h: Hearth, i: Item): String {
        val has = i.reached.filter { it != h.me }
        return if (i.family && has.size >= i.list.size - 1) getString(R.string.reached_all)
            else if (has.isNotEmpty()) getString(R.string.reached, names(has))
            else if (mineHeld(h, i)) getString(R.string.held)
            else getString(R.string.waiting, names(i.list.asIterable()))
    }

    private fun voice(r: Radio, i: Item) = if (i.time < r.now() - Voices.KEEP) getString(R.string.voice_gone)
        else if (r.hearth.missing(i)) "\u26a0  " + getString(R.string.voice_missing)
        else if (i.length == 0) getString(R.string.voice_coming)
        else "\u25b6  " + String.format("%d:%02d", i.length / 600, i.length / 10 % 60)

    private fun bubble(r: Radio, i: Item, time: String): View {
        val h = r.hearth
        if (i.kind == Item.DELETED) {
            val line = words(R.string.message_deleted, 14, false)
            line.setPadding(dp(16), dp(10), dp(16), dp(10))
            return line
        }
        val mine = i.author == h.me
        val under = (if (mine || !i.family && i.list.size == 2) "" else r.called(i.author) + "  ") + time +
            (if (mine) "  " + reached(h, i) else "") + (if (i.unsure || i.guest) "  " + getString(R.string.unsure) else "")
        val text = plain(if (i.kind == Item.TEXT) i.text else if (i.kind == Item.VOICE) voice(r, i) else "", 18f)
        text.setTextColor(if (mine) INK else FireView.CREAM)
        val small = plain(under, 13f)
        small.setTextColor(if (mine) INK else FireView.CREAM)
        val bubble = LinearLayout(this)
        bubble.orientation = LinearLayout.VERTICAL
        bubble.setPadding(dp(16), dp(10), dp(16), dp(10))
        bubble.background = round((if (mine) 0xFFFFD08A else if (i.family) 0xFF2F5A6E else 0xFF6B4A78).toInt(), 20)
        bubble.addView(text)
        bubble.addView(small)
        if (i.media()) picture(bubble, text, h, i)
        if (i.kind == Item.TEXT && i.text.startsWith(Shop.CART)) bubble.setOnClickListener { plans.shopping() }
        if (i.kind == Item.OUTING) outings.route(bubble, text, h, i)
        if (i.kind == Item.VOICE) bubble.setOnClickListener {
            if (h.missing(i)) missing()
            if (i.length > 0) {
                audible()
                r.play(i) // what there is of it
            }
        }
        if (text.text.startsWith("\u25b6")) text.textSize = 24f
        if (mine) bubble.setOnLongClickListener {
            AlertDialog.Builder(this).setMessage(R.string.delete_sure).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> h.delete(i) }.show()
            true
        }
        val row = LinearLayout(this)
        row.gravity = Gravity.BOTTOM or (if (mine) Gravity.END else Gravity.START)
        row.setPadding(dp(if (mine) 48 else 0), 0, dp(if (mine) 0 else 48), 0)
        if (!mine) {
            val face = ImageView(this)
            face.setImageBitmap(portrait(h.tribe.get(i.author)?.animal ?: 0))
            row.addView(face, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        row.addView(bubble)
        return row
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
        foot.addView(button(R.string.scan_photo, false) { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 2) })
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

    /** Ask only when the person wants the feature. Android calls Bluetooth scans location on older phones. */
    fun ask(code: Int, why: Int, vararg needs: String) {
        val old = (code == 4 || code == 11) && Build.VERSION.SDK_INT < 31
        AlertDialog.Builder(this).setMessage(getString(why) + (if (old) "\n\n" + getString(R.string.why_old_location) else "")).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.next_permission) { _, _ -> requestPermissions(needs, code) }.show()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<String>, granted: IntArray) {
        if (code == 12) outings.located()
        else if (code == 11) plugins.allowed()
        else if (granted.isEmpty()) return
        else if (granted.any { it != PackageManager.PERMISSION_GRANTED }) {
            if (code != 1) refused(code) // the weekly reminder offers notification settings
        } else when (code) {
            2 -> scanner()
            3 -> toast(R.string.press_again) // never start recording after a permission dialog
            4 -> reach(wish)
            5 -> camera()
            7 -> outings.outing()
            9 -> sound()
        }
    }

    private fun refused(code: Int) {
        val why = when (code) {
            2 -> R.string.why_scan
            4 -> R.string.blue_denied
            5 -> R.string.why_camera
            7 -> R.string.need_place
            else -> R.string.need_mic
        }
        AlertDialog.Builder(this).setMessage(why).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.app_settings) { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }.show()
    }

    // ---------------------------------------------------------------- small helpers

    fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    fun tell(text: Int) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    /** Something slow. What it gives is done on the screen afterwards. */
    fun interface Slow {
        fun run(): Runnable?
    }

    /** Does something slow away from the screen, then shows the outcome if we are still here. If we are not, it is "lost". */
    fun away(lost: () -> Unit = {}, job: Slow) {
        toast(R.string.up_wait)
        Thread({
            val then = try {
                job.run()
            } catch (e: IOException) {
                failed(e)
            } catch (e: RuntimeException) {
                failed(e)
            }
            runOnUiThread { if (isFinishing || isDestroyed) lost() else then?.run() }
        }, "away").start()
    }

    private fun failed(e: Exception): Runnable {
        Log.w("lumbre", "away", e)
        return Runnable { toast(R.string.up_failed) }
    }

    fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /** Shows a full-bleed screen and keeps "inner" clear of the status bar, buttons and keyboard. */
    @Suppress("DEPRECATION")
    fun show(root: View, inner: View) {
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        val l = inner.paddingLeft
        val t = inner.paddingTop
        val r = inner.paddingRight
        val b = inner.paddingBottom
        val bottomOnly = root !== inner && root !is ScrollView && backdrop == null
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

    fun words(text: Int, size: Int, title: Boolean): TextView {
        val v = TextView(this)
        v.setText(text)
        v.textSize = size.toFloat()
        v.setTextColor(FireView.CREAM)
        v.gravity = Gravity.CENTER
        if (title) v.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        else v.setLineSpacing(0f, 1.15f)
        return v
    }

    fun button(text: Int, main: Boolean, tap: View.OnClickListener?): Button {
        val b = Button(this, null, 0, 0)
        b.setText(text)
        b.textSize = 17f
        b.isAllCaps = false
        b.gravity = Gravity.CENTER
        b.isClickable = true
        b.isFocusable = true
        b.minHeight = dp(56)
        b.setPadding(dp(12), dp(8), dp(12), dp(8))
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.setTextColor(if (main) INK else FireView.CREAM)
        b.background = round(if (main) FLAME else 0x26FFF1D6, 28)
        b.setOnClickListener(tap)
        return b
    }

    private fun quiet(text: Int, tap: View.OnClickListener): Button {
        val b = button(text, false, tap)
        b.textSize = 15f
        b.background = round(0x80203733.toInt(), 26)
        return b
    }

    fun field(hint: String, value: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        e.setSingleLine()
        e.textSize = 19f
        e.setTextColor(INK)
        e.setHintTextColor(0x992B2230.toInt())
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        e.setPadding(dp(20), dp(14), dp(20), dp(14))
        e.background = round(FireView.CREAM, 16)
        return e
    }

    fun round(color: Int, radius: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        return g
    }

    private fun choose(v: ImageView, yes: Boolean) {
        v.background = round(if (yes) 0x59F99A2E else 0, 20)
        v.isSelected = yes
    }

    private fun portrait(kind: Int): Bitmap {
        val s = dp(68)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        Animal.draw(Canvas(b), Paint(Paint.ANTI_ALIAS_FLAG), s / 2f, s * (if (kind == 2) .66f else .56f), s * (if (kind == 2) .25f else .31f), kind, true, 0f)
        return b
    }

    fun wide(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(FILL, WRAP)
        p.setMargins(0, dp(top), 0, 0)
        return p
    }

    /** The word that sends something to the shopping list. */
    private class Lit : BackgroundColorSpan(FLAME) {
        override fun updateDrawState(p: TextPaint) {
            super.updateDrawState(p)
            p.color = INK
            p.isFakeBoldText = true
        }
    }

    companion object {
        /** A public test relay, so the app works on first launch. Any MQTT server can replace it. */
        private val RELAY = Server.OURS.last()
        const val FILL = LayoutParams.MATCH_PARENT
        const val WRAP = LayoutParams.WRAP_CONTENT
        const val DEEP = 0xFF17405A.toInt()
        const val INK = 0xFF2B2230.toInt()
        const val FLAME = 0xFFF99A2E.toInt()
        private const val ONCE = -1 // ways to be reached that are not kept
        private const val MEET = -2

        private val ICONS = listOf(R.string.personal_map to "🗺", R.string.camera to "📷", R.string.outing to "⛰\uFE0F", R.string.im_ok to "👍", R.string.where to "📍", R.string.help to "🆘", R.string.search to "🔍",
            R.string.up_now to "🎁", R.string.replay to "🔁", R.string.invite to "➕", R.string.family to "👪", R.string.reach to "📡", R.string.rename to "✏\uFE0F", R.string.loud to "🔊",
            R.string.sound to "🎧", R.string.signs to "❓", R.string.sleep_ok to "🔋", R.string.guard to "🚀", R.string.stop to "🌙", R.string.leave to "🚪", R.string.take to "💾", R.string.channel to "ℹ\uFE0F", R.string.move to "🚚",
            R.string.messages to "💬", R.string.together to "🤝", R.string.check to "🔐", R.string.new_phone to "📱", R.string.admin_on to "⭐", R.string.admin_off to "👤", R.string.expel to "🚫",
            R.string.later to "⏰", R.string.add_tribe to "🔥", R.string.this_tribe to "⛺", R.string.plugins to "🔌", R.string.thing_name to "✏\uFE0F", R.string.thing_now to "🔄", R.string.ears_when to "👂", R.string.pin to "📌", R.string.unpin to "📌", R.string.tribe_name to "✏\uFE0F",
            R.string.join to "🔳", R.string.light to "🔥", R.string.light_passing to "🎒")

        /** Only our own notifications know this word, so no other app can give us orders. */
        fun pass(c: Context): String {
            val p = Vault.prefs(c)
            val had = p.getString("pass", null) ?: ""
            if (had.isNotEmpty()) return had
            val s = Voices.name(Keys.random(16))
            p.edit().putString("pass", s).commit()
            return s
        }

        /** Tells what is written in a field, each time that it changes. */
        fun watch(heard: (String) -> Unit): TextWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(e: Editable) = heard(e.toString())
        }

        /** The word that sends it to the shopping list lights up, so that it is clear where it goes. */
        private fun light(words: Editable, end: Int) {
            for (o in words.getSpans(0, words.length, Lit::class.java)) words.removeSpan(o)
            if (end > 0) words.setSpan(Lit(), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
