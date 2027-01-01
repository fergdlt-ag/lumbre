package app.lumbre

import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

/** Leaving one of our messages in a place, and what we find when we get to one: see Pins. */
class PinPages(a: MainActivity) : Pages(a) {
    private val locator = Locator(a)
    private var choosing: MapView? = null

    override fun leave() {
        pause()
        choosing = null
    }

    override fun pause() = locator.stop()

    override fun granted(what: Int) {
        if (what == Allow.NEAR) choosing?.let { around(it) }
    }

    private fun page(): LinearLayout {
        a.leaveAll()
        viewing = true
        a.returnChat = true
        val root = a.column()
        root.setBackgroundColor(Screen.DEEP)
        root.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        root.addView(a.backArrow())
        return root
    }

    private fun rest(): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(Screen.FILL, 0, 1f)
        p.setMargins(0, a.dp(8), 0, a.dp(8))
        return p
    }

    /** Where it waits, and how near one has to be. */
    fun choose(i: Item) {
        val h = Radio.on?.hearth ?: return
        val was = h.pins.of(i)
        val root = page()
        val map = MapView(a, false)
        root.addView(a.words(R.string.pin_help, 17, false), a.wide(4))
        map.contentDescription = a.getString(R.string.pin_map)
        map.goal = was?.at()
        map.near = was?.near ?: Pin.NEAR[1]
        map.tap = MapView.Tap { lat, lon ->
            map.goal = intArrayOf(lat, lon)
            map.invalidate()
        }
        root.addView(map, rest())
        root.addView(a.words(R.string.pin_near, 15, false))
        val how = LinearLayout(a)
        val each = Pin.NEAR.map { metres ->
            a.button(R.string.pin_near, false) {
                map.near = metres
                map.invalidate()
                for (n in 0 until how.childCount) mark(how.getChildAt(n) as Button, Pin.NEAR[n] == metres)
            }.also {
                it.text = a.getString(R.string.pin_metres, metres)
                it.textSize = 16f
            }
        }
        for ((n, b) in each.withIndex()) {
            mark(b, Pin.NEAR[n] == map.near)
            how.addView(b, a.share(Screen.WRAP, if (n == 0) 0 else 6))
        }
        root.addView(how, a.wide(4))
        val last = LinearLayout(a)
        last.addView(a.button(R.string.search_near, false) { around(map) }, a.share(Screen.WRAP, 0))
        last.addView(a.button(R.string.pin_put, true) {
            val at = map.goal
            if (at == null) a.toast(R.string.pin_where)
            else if (h.pins.put(i, at, map.near)) a.goBack()
            else a.toast(R.string.pin_not)
        }, a.share(Screen.WRAP, 8))
        root.addView(last, a.wide(8))
        choosing = map
        if (was == null) locator.near()?.let { map.go(it[0] / 1e6, it[1] / 1e6, 15.0) }
        a.show(root, root)
    }

    private fun mark(b: Button, chosen: Boolean) {
        b.background = a.round(if (chosen) FireView.CREAM else 0x33FFFFFF, 22)
        b.setTextColor(if (chosen) Screen.INK else FireView.CREAM)
        b.isSelected = chosen
    }

    /** To where we are, and there it waits unless another place is tapped. */
    private fun around(map: MapView) = locator.fix { at ->
        map.goal = at
        map.go(at[0] / 1e6, at[1] / 1e6, 15.0)
        map.invalidate()
    }

    /** What waits there. The place on the map, whose it is, and one tap to hear it. */
    fun open(i: Item) {
        val r = Radio.on ?: return
        val p = r.hearth.pins.of(i) ?: return
        val root = page()
        root.addView(a.words(R.string.pin_map, 22, true).also { if (i.author != r.hearth.me) it.text = a.getString(R.string.pin_title, r.called(i.author)) })
        val map = MapView(a, false)
        map.contentDescription = a.getString(R.string.pin_map)
        map.goal = p.at()
        map.near = p.near
        root.addView(map, rest())
        if (i.kind == Item.TEXT) {
            val words = ScrollView(a)
            words.addView(a.plain(i.text, 20f).also { it.setTextColor(FireView.CREAM) })
            root.addView(words, LinearLayout.LayoutParams(Screen.FILL, a.dp(140)))
        } else if (i.media()) {
            val box = a.column()
            box.gravity = Gravity.CENTER_HORIZONTAL
            val how = a.plain("", 18f)
            how.setTextColor(FireView.CREAM)
            box.addView(how)
            a.photos.picture(box, how, r.hearth, i)
            root.addView(box, a.wide(8))
        } else if (!r.hearth.pins.here(i)) root.addView(a.words(if (i.time < r.now() - Voices.KEEP) R.string.voice_gone else R.string.voice_coming, 18, false), a.wide(8))
        else root.addView(a.button(R.string.pin_hear, true) {
            a.volume.audible()
            r.play(i)
        }, a.wide(8))
        root.addView(a.button(R.string.pin_talk, false) { a.chats.open(r.hearth, i.circle()) }, a.wide(8))
        a.show(root, root)
    }
}
