package app.lumbre

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.TreeSet

/** The one window of Lumbre. It says which subject has the screen, and passes on what Android and the radio say. What stands there is in the Pages of each. */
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
    @JvmField val pins = PinPages(this)
    @JvmField val shadows = ShadowPages(this)
    @JvmField val fires = FirePages(this)
    @JvmField val joins = JoinPages(this)
    val more = MorePages(this)
    val volume = Volume(this)
    @JvmField val calls = CallPages(this)
    private val pages = listOf(calls, plans, outings, photos, chats, tribes, fires, plugins, take, volume, joins, more, people, pins, shadows) // Back goes to the first that wants it

    // What to open as soon as the radio is there
    private var pendingChat: Long? = null
    private var pendingCamp = -1
    private var pendingThings = false         // the page of the things at home
    private var pendingPin: String? = null    // a message that waits where we are: which one, and since when
    private var pendingPlans = false          // the drawer, once the conversation is there
    private var restoreChat = false

    val chosen: MutableSet<Int> = TreeSet()   // who hears us; nobody named means everybody
    var returnChat = false                    // where Back goes from a picture or a map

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
            if (shadows.urgent()) shadows.open()
            return
        }
        home()
        if (b != null) {
            restoreChat = b.getBoolean("chat")
            if (b.containsKey("pending")) pendingChat = b.getLong("pending")
            return
        }
        val action = intent.action
        if (action == "shadow" && pass(this) == intent.getStringExtra("pass") || (action == null || action == Intent.ACTION_MAIN) && shadows.urgent()) { // it is going on, or was cut: that comes first
            shadows.open()
            return
        }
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
        if (all == "shadow" && pass(this) == i.getStringExtra("pass")) return shadows.open()
        if (!Vault.any(this) || pass(this) != i.getStringExtra("pass")) return
        val at = all.indexOf('@')
        pendingCamp = if (at < 0) -1 else all.substring(at + 1).toInt()
        val a = if (at < 0) all else all.substring(0, at)
        val r = Radio.on
        if (a == "call") calls.open()
        else if (a == "outing") window.decorView.post { outings.outing() }
        else if (a == "things") {
            pendingThings = true
            refresh()
        } else if (a.startsWith("pin ")) {
            pendingPin = a.substring(4)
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
            if (r.nearby.mode() == Reach.ASK) more.offer()
            else more.reach(r.nearby.mode())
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
    fun below(corner: View, aside: Int) = corner.setOnApplyWindowInsetsListener { v, i ->
        v.translationX = (dp(aside) + (if (aside > 0) i.systemWindowInsetLeft else -i.systemWindowInsetRight)).toFloat()
        v.translationY = (dp(8) + i.systemWindowInsetTop).toFloat()
        i
    }

    /** Another screen comes: this one lets go of everything it has. */
    fun leaveAll() {
        for (p in pages) {
            p.leave()
            p.viewing = false
        }
    }

    /** Without us. */
    fun names(people: Iterable<Int>): String {
        val r = Radio.on ?: return ""
        return people.filter { it != r.hearth.me }.joinToString(", ") { r.called(it) }
    }

    /** Draws what the radio knows. Called whenever anything changes. */
    fun refresh() {
        val r = Radio.on
        if (calls.comes()) return
        if (r != null && (elsewhere(r) || opened(r.hearth))) return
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
        val pin = pendingPin
        if (pin != null && r.hearth.me != 0) {
            pendingPin = null
            val i = r.hearth.story.get(pin.substringBefore(' ').toLong())
            if (i != null) {
                chats.open(r.hearth, i.circle()) // Back goes there
                if ("${r.hearth.pins.of(i)?.time}" == pin.substringAfter(' ')) pins.open(i) // not if it has moved meanwhile
                return true
            }
        }
        if (TribePages.many() && atFire() && !tribes.shown()) { // the second one has come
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

    fun atFire() = fires.fire != null

    fun playing() = photos.playing()

    fun inChat() = chats.isOpen()

    /** After sending anything: did it have a way out? */
    fun sent() {
        val r = Radio.on ?: return
        r.nearby.wrote()
        tribes.said()
        if (r.nearby.offer(true)) more.offer()
    }

    fun home() = fires.home()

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
