package app.lumbre

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Over every screen, while somebody sees where we are: who, and a button to stop. */
class RedBar(private val a: MainActivity) {
    private var bar: LinearLayout? = null // the one on this screen

    /** A new screen: the bar has to be laid over it again. */
    fun shown() {
        bar = null
        draw()
    }

    /** The room that the red bar needs at the top. */
    fun room() = if (bar?.visibility == View.VISIBLE) a.dp(BAR) else 0

    fun draw() {
        val who = Radio.on?.watchers()
        val bar = bar ?: if (who == null) return else make()
        this.bar = bar
        val was = bar.visibility == View.VISIBLE
        if (who == null) bar.visibility = View.GONE
        else if (who != bar.tag || !was) {
            bar.removeAllViews()
            bar.tag = who
            bar.visibility = View.VISIBLE
            val text = a.words(R.string.share_on, 15, true)
            text.text = "📍  " + a.getString(R.string.share_on, who)
            text.gravity = Gravity.CENTER_VERTICAL
            text.maxLines = 2
            bar.addView(text, LinearLayout.LayoutParams(0, a.dp(BAR), 1f))
            val stop = a.button(R.string.share_off, true) { unshare() }
            stop.textSize = 14f
            bar.addView(stop, LinearLayout.LayoutParams(Screen.WRAP, a.dp(BAR - 8)))
        }
        if (was != (who != null)) a.window.decorView.requestApplyInsets()
    }

    private fun make(): LinearLayout {
        val bar = LinearLayout(a)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(0xFFB3261E.toInt())
        bar.visibility = View.GONE
        bar.setOnApplyWindowInsetsListener { _, i ->
            @Suppress("DEPRECATION") bar.setPadding(a.dp(14), i.systemWindowInsetTop, a.dp(8), 0)
            i
        }
        a.addContentView(bar, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP, Gravity.TOP))
        return bar
    }

    private fun unshare() {
        AlertDialog.Builder(a).setTitle(R.string.share_off).setMessage(R.string.share_sure)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.im_back) { _, _ ->
                val r = Radio.on
                val c = r?.out()
                if (c != null) {
                    r.go(c)
                    c.hearth.outings.outing()?.let { r.back(it, true) }
                }
            }
            .setPositiveButton(R.string.share_yes) { _, _ -> Radio.on?.unshare() }.show()
    }

    companion object {
        private const val BAR = 52
    }
}
