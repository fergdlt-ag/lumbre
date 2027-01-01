package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** Coming in: the welcome, who we are, and the scanner that reads an invitation. */
class JoinPages(a: MainActivity) : Pages(a) {
    private var naming = false         // they are saying who they are
    private var animal = 0             // chosen, and not written down yet
    var scan: ScanView? = null         // the camera, while it looks for an invitation
        private set

    override fun leave() {
        naming = false
        scan?.close()
        scan = null
    }

    /** The camera does not look when nobody does. */
    override fun pause() {
        if (scan != null) welcome()
    }

    override fun back(): Boolean {
        if (scan == null && !naming) return false
        a.begin()
        return true
    }

    override fun granted(what: Int) {
        if (what == Allow.SCAN) scanner()
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.CODE && file != null) a.away { // a photo of the invitation, taken with any camera
            val raw = Pictures.invitation(Pictures.fromGallery(a, file))
            val k = Keys.fromBytes(raw)
            Runnable { if (k != null) scanned(k) else a.tell(if (Keys.ours(raw)) R.string.scan_old else R.string.scan_none) }
        }
    }

    fun welcome() {
        a.leaveAll()
        a.chosen.clear()
        val page = a.page()
        page.gravity = Gravity.CENTER_VERTICAL
        val mark = ImageView(a)
        mark.setImageResource(R.mipmap.icon)
        val config = a.resources.configuration
        val compact = config.screenHeightDp < 740 || config.fontScale > 1.15f
        val side = a.dp(if (compact) 96 else 150)
        val big = LinearLayout.LayoutParams(side, side)
        big.gravity = Gravity.CENTER_HORIZONTAL
        big.setMargins(0, 0, 0, a.dp(if (compact) 12 else 20))
        page.addView(mark, big)
        page.addView(a.words(R.string.app_name, 40, true))
        page.addView(a.words(R.string.hello, 21, false), a.wide(4))
        page.addView(a.words(R.string.hello_more, 16, false), a.wide(10))
        page.addView(a.button(R.string.join, true) { scan() }, a.wide(if (compact) 20 else 40))
        page.addView(a.button(R.string.light, false) { who(null) }, a.wide(12))
        page.addView(a.quiet(R.string.personal_map) { a.personalMap() }, a.wide(8))
        page.addView(a.quiet(R.string.shadow) { a.shadows.open() }, a.wide(8))
    }

    /** A name and an animal, and in. With a QR we join a family, without one we start it. */
    fun who(invitation: Keys?) {
        a.leaveAll()
        naming = true
        animal = a.prefs.getInt("animal", 0)
        val page = a.page()
        if (Vault.any(a)) page.addView(a.backArrow())
        page.addView(a.words(R.string.who, 30, true))
        page.addView(a.words(R.string.pick, 17, false), a.wide(4))
        page.addView(animals(), centered())
        val name = a.field(a.getString(R.string.your_name), ourName())
        page.addView(name, a.wide(8))
        val names = a.tribes.names(page)
        page.addView(a.button(R.string.enter, true) { if (a.tribes.named(names) && introduce(name)) enter(invitation, names) }, a.wide(16))
        if (invitation == null) page.addView(a.button(R.string.own_relay, false) { a.tribes.askRelay() }, a.wide(12))
    }

    fun animals(): GridLayout {
        val grid = GridLayout(a)
        grid.columnCount = 4
        val names = a.resources.getStringArray(R.array.animals)
        val cells = List(Animal.COUNT) { ImageView(a) }
        for ((i, v) in cells.withIndex()) {
            v.setImageBitmap(Animal.portrait(a.dp(68), i))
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
            g.height = a.dp(68)
            g.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
            grid.addView(v, g)
        }
        return grid
    }

    private fun choose(v: ImageView, yes: Boolean) {
        v.background = a.round(if (yes) 0x59F99A2E else 0, 20)
        v.isSelected = yes
    }

    private fun centered(): LinearLayout.LayoutParams {
        val center = LinearLayout.LayoutParams(Screen.FILL, Screen.WRAP)
        center.gravity = Gravity.CENTER_HORIZONTAL
        center.setMargins(0, a.dp(20), 0, a.dp(16))
        return center
    }

    private fun introduce(name: EditText): Boolean {
        val n = Packet.fit(name.text.toString())
        if (n.isEmpty()) {
            name.error = a.getString(R.string.need_name)
            name.requestFocus()
            return false
        }
        a.prefs.edit().putString("name", n).putInt("animal", animal).commit()
        return true
    }

    fun ourName() = a.prefs.getString("name", null) ?: ""

    private fun enter(invitation: Keys?, names: Array<EditText?>) {
        val firstFamily = !Vault.any(a)
        a.tribes.enter(invitation, names)
        a.home()
        Radio.start(a)
        if (firstFamily && Build.VERSION.SDK_INT >= 33 && !a.allowed(Manifest.permission.POST_NOTIFICATIONS))
            a.ask(Allow.NOTICES, R.string.why_notices, Manifest.permission.POST_NOTIFICATIONS)
    }

    fun rename() {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(a.dp(16), a.dp(8), a.dp(16), 0)
        box.setBackgroundColor(Screen.DEEP)
        animal = a.prefs.getInt("animal", 0)
        val f = a.field(a.getString(R.string.your_name), ourName())
        val arrow = RoundButton.Back(a, null)
        box.addView(arrow, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
        box.addView(animals(), centered())
        box.addView(f, a.wide(0))
        box.addView(View(a), a.wide(16))
        val scroll = ScrollView(a)
        scroll.addView(box)
        val dialog = AlertDialog.Builder(a).setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val r = Radio.on
                if (introduce(f) && r != null) {
                    for (c in r.camps) {
                        c.hearth.name = ourName()
                        c.hearth.animal = animal
                        r.later({ c.hearth.hello() }, 0)
                    }
                    a.refresh()
                }
            }.show()
        arrow.setOnClickListener { dialog.cancel() }
    }

    /** Forgets everything on this phone, and begins again. */
    fun startOver() {
        Radio.on?.let { r ->
            for (c in r.camps) c.hearth.forgotten = true
            r.stop()
        }
        Vault.clear(a)
        welcome()
    }

    fun scan() {
        if (a.allowed(Manifest.permission.CAMERA)) scanner()
        else a.ask(Allow.SCAN, R.string.why_scan, Manifest.permission.CAMERA)
    }

    private fun scanner() {
        val view = ScanView(a) { scanned(it) }
        scan = view
        val hint = a.words(R.string.scan_help, 18, false)
        hint.setPadding(0, 0, 0, a.dp(12))
        view.onOld = Runnable { hint.setText(R.string.scan_old) }
        view.onSlow = Runnable { hint.text = a.getString(R.string.scan_slow, view.looks) }
        val foot = LinearLayout(a)
        foot.orientation = LinearLayout.VERTICAL
        foot.setBackgroundColor(0xCC17405A.toInt())
        foot.setPadding(a.dp(24), a.dp(16), a.dp(24), a.dp(16))
        foot.addView(hint)
        foot.addView(a.button(R.string.scan_photo, false) { a.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), Bring.CODE) })
        val root = FrameLayout(a)
        root.addView(view, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        root.addView(foot, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP, Gravity.BOTTOM))
        a.overlayArrow(root)
        a.show(root, foot)
    }

    /** The camera has read an invitation. */
    fun scanned(k: Keys) {
        a.window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (TribePages.inside(k)) {
            a.home()
            a.tell(R.string.same_tribe)
        } else if (!k.returning() || Vault.any(a)) who(k)
        else enter(k, arrayOfNulls(2))
    }
}
